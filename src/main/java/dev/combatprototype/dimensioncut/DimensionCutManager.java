package dev.combatprototype.dimensioncut;

import dev.combatprototype.defense.BodyslamManager;
import dev.combatprototype.ultimate.UltimateCooldown;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.ability.Ability;
import dev.combatprototype.ability.AbilityRequest;
import dev.combatprototype.ability.AbilityTransaction;
import dev.combatprototype.ability.AbilityTransactions;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.CombatDamageSources;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.SlashVolume;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.DerivedPermission;
import dev.combatprototype.defense.DerivedSkillInput;
import dev.combatprototype.defense.DefenseProtection;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.network.DimensionCutStatePayload;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.slf4j.Logger;

/** Server-owned Dimension Cut execution and presentation. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class DimensionCutManager {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<UUID, ActiveCut> ACTIVE = new HashMap<>();
    private static final Map<UUID, Long> LAST_TOKENS = new HashMap<>();
    private static final ThreadLocal<HitScope> HIT = new ThreadLocal<>();

    private static final class ActiveCut {
        final ServerPlayer player;
        final ServerLevel level;
        final UUID instanceId = UUID.randomUUID();
        final UUID source;
        final long token;
        final long started;
        final boolean confirmed;
        final int slot;
        final ItemStack sword;
        final DimensionCutSession<CombatTargets.Target> timeline;
        final List<LivingEntity> targetHolds = new ArrayList<>();
        Vec3 origin;
        dev.combatprototype.attack.PveDamage.Snapshot stats;
        float yaw;
        float pitch;
        boolean holdReserved;
        boolean sourceDetached;
        AbilityTransaction.Execution execution;
        boolean fullSent;
        long lastKeepAlive;
        long lastProgress = -1;
        int sequence;
        Set<UUID> viewers = Set.of();

        ActiveCut(ServerPlayer player, long token, UUID source, boolean confirmed) {
            this.player = player;
            this.token = token;
            this.source = source;
            this.confirmed = confirmed;
            level = player.serverLevel();
            started = ParryManager.clock(player);
            lastKeepAlive = started;
            slot = player.getInventory().selected;
            sword = player.getMainHandItem().copy();
            timeline = new DimensionCutSession<>(started, CombatConfig.DIMENSION_CUT_NORMAL_TICKS.get(),
                    CombatConfig.DIMENSION_CUT_PERFECT_TICKS.get());
            origin = player.position();
            yaw = CombatAim.yaw(player);
            pitch = CombatAim.pitch(player);
        }
    }

    private static final class HitScope {
        final ActiveCut cut;
        final CombatTargets.Target target;
        final DamageSource source;
        boolean attackPermit = true;
        boolean damagePermit = true;
        HitScope(ActiveCut cut, CombatTargets.Target target, DamageSource source) {
            this.cut = cut;
            this.target = target;
            this.source = source;
        }
    }

    /** Immutable server view, including the fixed DEC-01=B audience for a later input/state adapter. */
    public record Snapshot(UUID instanceId, UUID owner, UUID timeStopSource, ResourceKey<Level> dimension,
                           long token, long started, DimensionCutSession.Stage stage, DimensionCutSession.Branch branch,
                           long firstFullTick, long performanceStarted, long performanceEnds, Vec3 origin,
                           float yaw, float pitch, Set<UUID> audience, int targetCount) {}

    public static Snapshot snapshot(ServerPlayer player) {
        ActiveCut cut = ACTIVE.get(player.getUUID());
        if (cut == null || cut.player != player) return null;
        if (!valid(cut)) { end(cut); return null; }
        return new Snapshot(cut.instanceId, player.getUUID(), cut.source, cut.level.dimension(), cut.token, cut.started,
                cut.timeline.stage(), cut.timeline.branch(), cut.timeline.firstFullTick(), cut.timeline.performanceStarted(),
                cut.timeline.performanceEnds(), cut.origin, cut.yaw, cut.pitch, cut.viewers, cut.timeline.targets().size());
    }

    public static boolean isActorActive(Entity actor) {
        if (actor.level().isClientSide) return false;
        ActiveCut cut = ACTIVE.get(actor.getUUID());
        return cut != null && cut.player == actor && cut.timeline.performing();
    }

    public static boolean protects(Entity actor) {
        ActiveCut cut = ACTIVE.get(actor.getUUID());
        return cut != null && cut.player == actor && cut.execution != null && cut.timeline.performing()
                && EntityFreezeManager.hasSource(actor, cut.instanceId);
    }

    /** Legacy charge harness for isolated GameTest players. */
    public static boolean start(ServerPlayer player, long token) {
        if (BuiltinDefenseEffects.isLivePlayer(player) || token <= LAST_TOKENS.getOrDefault(player.getUUID(), 0L)) return false;
        LAST_TOKENS.put(player.getUUID(), token);
        if (AttackWindup.committed(player) || BodyslamManager.isBusy(player)
                || UltimateCooldown.remaining(player, UltimateCooldown.Kind.DIMENSION_CUT) > 0) return false;
        ActiveCut previous = ACTIVE.get(player.getUUID());
        if (previous != null) {
            if (previous.player == player && previous.timeline.performing()) return false;
            end(previous);
        }
        if (!player.isShiftKeyDown() || !validStart(player)) return false;
        UUID stop = TimeStopManager.sourceId(player);
        if (stop == null) return false;
        ActiveCut cut = new ActiveCut(player, token, stop, false);
        ACTIVE.put(player.getUUID(), cut);
        sync(cut, DimensionCutStatePayload.CHARGE_START, "start");
        return true;
    }

    public static boolean executeConfirmed(DerivedSkillInput.UltimateIntent intent) {
        var player = intent.player();
        var stop = intent.source();
        if (intent.ability() != Ability.DIMENSION_CUT || !player.server.isSameThread()
                || ACTIVE.containsKey(player.getUUID()) || AttackWindup.committed(player) || BodyslamManager.isBusy(player)
                || !validStart(player) || UltimateCooldown.remainingShared(player) != 0
                || !Objects.equals(stop, TimeStopManager.sourceId(player))
                || stop != null && TimeStopManager.execution(player, stop) != intent.parent()) return false;
        var cut = new ActiveCut(player, intent.token(), stop, true);
        ACTIVE.put(player.getUUID(), cut);
        return release(cut, intent);
    }

    private static boolean validStart(ServerPlayer player) {
        return ChargeControl.validPosture(player) && !player.isRemoved() && !player.hasDisconnected()
                && !StunManager.isStunned(player) && !CombatStatus.blocksActions(player)
                && player.containerMenu == player.inventoryMenu && !ChargeManager.isCharging(player)
                && !SwordSlashHandler.isSlashing(player) && WeaponClassifier.classify(player.getMainHandItem()) == ChargeKind.SWORD;
    }

    public static void keepAlive(ServerPlayer player, long token) {
        ActiveCut cut = matching(player, token);
        if (cut == null) return;
        if (!valid(cut) || !cut.timeline.advance(ParryManager.clock(player), true)) { end(cut); return; }
        cut.lastKeepAlive = ParryManager.clock(player);
        syncCharge(cut);
    }

    public static boolean release(ServerPlayer player, long token) {
        ActiveCut cut = matching(player, token);
        return cut != null && !cut.confirmed && cut.timeline.stage() == DimensionCutSession.Stage.CHARGING && release(cut, null);
    }

    private static boolean release(ActiveCut cut, DerivedSkillInput.UltimateIntent intent) {
        var player = cut.player;
        try {
            if (!valid(cut)) { end(cut); return false; }
            if (!cut.confirmed && (!cut.timeline.advance(ParryManager.clock(player), true) || cut.timeline.firstFullTick() < 0)) {
                end(cut);
                return false;
            }
            syncCharge(cut);
            cut.origin = player.position();
            cut.yaw = CombatAim.yaw(player);
            cut.pitch = CombatAim.pitch(player);
            List<CombatTargets.Target> targets = targets(cut);
            List<CombatTargets.Target> toHold = cut.confirmed ? controllableTargets(cut, targets) : List.of();
            Set<UUID> audience = audience(cut);
            // Candidate/adaptor callbacks may end or replace the source. Revalidate before reserving it.
            if (!valid(cut)) { end(cut); return false; }
            var parent = TimeStopManager.execution(player, cut.source);
            long now = ParryManager.clock(player);
            boolean released = cut.confirmed ? cut.timeline.beginPerfect(now, targets, audience)
                    : cut.timeline.release(now, true, targets, audience) != DimensionCutSession.Branch.NONE;
            if (!released) { end(cut); return false; }
            if (cut.confirmed || parent != null) {
                if (cut.confirmed && parent != intent.parent() || cut.timeline.branch() != DimensionCutSession.Branch.PERFECT) {
                    end(cut);
                    return false;
                }
                cut.execution = AbilityTransactions.commit(cut.confirmed ? intent.request(UltimateCooldown.remainingShared(player) == 0)
                        : AbilityRequest.derived(player, Ability.DIMENSION_CUT, parent, cooldownReady(player)));
                if (cut.execution == null) { end(cut); return false; }
                AbilityTransactions.onAbort(cut.execution, () -> end(cut, "transaction_abort"));
            }
            if (cut.source != null) {
                if (!TimeStopManager.beginDimensionCut(player, cut.source, cut.instanceId, cut.timeline.durationTicks())) {
                    AbilityTransactions.fail(cut.execution);
                    end(cut);
                    return false;
                }
                cut.holdReserved = true;
            }
            // Reuse source-owned control for fixed position/yaw, item-use gates and movement packets.
            // Removing this instance's source never thaws an unrelated freeze.
            boolean frozen;
            try { frozen = EntityFreezeManager.addSource(player, cut.instanceId); }
            finally {
                if (EntityFreezeManager.hasSource(player, cut.instanceId)) AbilityTransactions.benefit(cut.execution);
            }
            if (!frozen || !valid(cut)) {
                if (!frozen) AbilityTransactions.fail(cut.execution);
                end(cut);
                return false;
            }
            if (cut.confirmed) acquireTargets(cut, toHold);
            if (!valid(cut)) { end(cut); return false; }
            cut.viewers = cut.confirmed && (cut.source == null || cut.sourceDetached) ? participants(cut) : cut.timeline.audience();
            cut.stats=dev.combatprototype.attack.PveDamage.snapshot(player);
            if (!cut.confirmed) UltimateCooldown.start(player, UltimateCooldown.Kind.DIMENSION_CUT);
            sync(cut, DimensionCutStatePayload.CUT_START, "release");
            return true;
        } catch (RuntimeException error) {
            LOGGER.error("Dimension cut release failed for {}", player.getUUID(), error);
            AbilityTransactions.fail(cut.execution, error);
            end(cut);
            return false;
        }
    }

    private static boolean cooldownReady(ServerPlayer player) {
        return UltimateCooldown.remaining(player, UltimateCooldown.Kind.DIMENSION_CUT) == 0;
    }

    private static ActiveCut matching(ServerPlayer player, long token) {
        ActiveCut cut = ACTIVE.get(player.getUUID());
        return cut != null && cut.player == player && cut.token == token ? cut : null;
    }

    private static void syncCharge(ActiveCut cut) {
        if (cut.timeline.stage() != DimensionCutSession.Stage.CHARGING) return;
        long elapsed = ParryManager.clock(cut.player) - cut.started;
        if (!cut.fullSent && cut.timeline.firstFullTick() >= 0) {
            cut.fullSent = true;
            cut.lastProgress = elapsed;
            sync(cut, DimensionCutStatePayload.CHARGE_FULL, "full");
        } else if (elapsed > cut.lastProgress && elapsed % 4 == 0) {
            cut.lastProgress = elapsed;
            sync(cut, DimensionCutStatePayload.CHARGE_PROGRESS, "progress");
        }
    }

    private static void sync(ActiveCut cut, byte stage, String reason) {
        Set<UUID> recipients = new HashSet<>(cut.viewers);
        recipients.add(cut.player.getUUID());
        sync(cut, stage, reason, recipients);
    }

    private static void sync(ActiveCut cut, byte stage, String reason, Set<UUID> recipients) {
        long phaseStart = cut.timeline.performanceStarted() >= 0 ? cut.timeline.performanceStarted() : cut.started;
        int duration = cut.timeline.branch() == DimensionCutSession.Branch.NONE ? DimensionCutSession.CHARGE_TICKS : cut.timeline.durationTicks();
        int elapsed = (int) Math.clamp(ParryManager.clock(cut.player) - phaseStart, 0, Integer.MAX_VALUE);
        if (cut.timeline.branch() != DimensionCutSession.Branch.NONE) elapsed = Math.min(elapsed, duration);
        int sequence = ++cut.sequence;
        for (UUID viewerId : recipients) {
            ServerPlayer viewer = cut.player.getServer().getPlayerList().getPlayer(viewerId);
            if (viewer == null || viewer.hasDisconnected() || viewer.connection == null
                    || viewer.connection.getConnection().channel() == null
                    || !viewer.connection.hasChannel(DimensionCutStatePayload.TYPE)) continue;
            var payload = new DimensionCutStatePayload(cut.instanceId, cut.player.getId(), cut.player.getUUID(),
                    cut.level.dimension().location(), cut.source == null ? DimensionCutStatePayload.NO_INSTANCE : cut.source,
                    cut.token, sequence, stage, (byte) cut.timeline.branch().ordinal(),
                    cut.started, phaseStart, elapsed, duration, cut.origin, cut.yaw, cut.pitch, (float) DimensionCutTargets.RADIUS,
                    (cut.stats==null?0:cut.timeline.branch().damage(cut.stats)), cut.viewers.contains(viewerId), DimensionCutStatePayload.ORBIT_SPEC, reason);
            send(viewer, payload);
        }
    }

    private static void send(ServerPlayer viewer, DimensionCutStatePayload payload) {
        try {
            PacketDistributor.sendToPlayer(viewer, payload);
        } catch (RuntimeException error) {
            // A disconnected viewer or presentation packet must never interrupt settlement/cleanup.
            LOGGER.warn("Dimension cut state delivery failed for {}", viewer.getUUID(), error);
        }
    }

    private static boolean valid(ActiveCut cut) {
        ServerPlayer player = cut.player;
        if (ACTIVE.get(player.getUUID()) != cut || player.serverLevel() != cut.level || player.isRemoved() || player.hasDisconnected()
                || !ChargeControl.validPosture(player) || StunManager.isStunned(player) || EvasiveEffects.isPhased(player)
                || player.containerMenu != player.inventoryMenu || player.getInventory().selected != cut.slot
                || !ItemStack.isSameItemSameComponents(cut.sword, player.getMainHandItem())
                || WeaponClassifier.classify(player.getMainHandItem()) != ChargeKind.SWORD
                || ChargeManager.isCharging(player) || SwordSlashHandler.isSlashing(player)
                || TimeStopGrabManager.isActorActive(player) || FinisherManager.isActorActive(player) || PhaseDashManager.isActorActive(player)) return false;
        if (cut.timeline.performing()) {
            return EntityFreezeManager.hasSource(player, cut.instanceId) && EntityFreezeManager.sources(player).size() == 1
                    && (!cut.confirmed || AbilityTransactions.ownsExecution(player, cut.execution, Ability.DIMENSION_CUT))
                    && (cut.source == null || cut.sourceDetached || cut.holdReserved
                    && (TimeStopManager.dimensionCutActive(player, cut.source, cut.instanceId) || cut.sourceDetached));
        }
        return cut.timeline.stage() == DimensionCutSession.Stage.CHARGING && !EntityFreezeManager.isFrozen(player)
                && Objects.equals(cut.source, TimeStopManager.sourceId(player));
    }

    private static List<CombatTargets.Target> targets(ActiveCut cut) {
        double radius = DimensionCutTargets.RADIUS;
        Vec3 origin = cut.origin;
        AABB search = new AABB(origin.x - radius, origin.y - radius, origin.z - radius,
                origin.x + radius, origin.y + radius, origin.z + radius).inflate(1.0E-7);
        var selected = new DimensionCutTargets<CombatTargets.Target>();
        for (Entity struck : cut.level.getEntities(cut.player, search, entity -> !entity.isRemoved() && !entity.isSpectator())) {
            if (!insideVolume(cut, struck)) continue;
            var resolved = ForcedHealthDamage.resolve(struck);
            if (resolved == null || !CombatTargets.legal(cut.player, struck, resolved.core())) continue;
            selected.add(resolved.core().getUUID(), new CombatTargets.Target(struck, resolved.core()), struck instanceof PartEntity<?>);
        }
        return selected.snapshot();
    }

    private static boolean insideVolume(ActiveCut cut, Entity entity) {
        var origin = cut.origin;
        var box = entity.getBoundingBox();
        return DimensionCutTargets.intersects(origin.x, origin.y, origin.z,
                new SlashVolume.Bounds(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ));
    }

    private static List<CombatTargets.Target> controllableTargets(ActiveCut cut, List<CombatTargets.Target> targets) {
        var source = CombatDamageSources.dimensionCut(cut.player);
        return targets.stream().filter(target -> canControl(cut, target, source) && DerivedPermission.allowed(cut.player, target)).toList();
    }

    private static boolean canControl(ActiveCut cut, CombatTargets.Target target, DamageSource source) {
        return validTarget(cut, target) && DerivedPermission.permitsControl(target, source);
    }

    private static void acquireTargets(ActiveCut cut, List<CombatTargets.Target> targets) {
        var source = CombatDamageSources.dimensionCut(cut.player);
        for (var target : targets) {
            if (!valid(cut)) return;
            if (!canControl(cut, target, source)) continue;
            LivingEntity core = target.core();
            // Register the lease before adapter callbacks can terminate this cast.
            cut.targetHolds.add(core);
            if (!EntityFreezeManager.addSource(core, cut.instanceId)) cut.targetHolds.remove(core);
        }
    }

    private static Set<UUID> audience(ActiveCut cut) {
        ServerPlayer player = cut.player;
        TimeStopManager.Snapshot stop = TimeStopManager.snapshot(player);
        Vec3 center = stop == null ? cut.origin : stop.center();
        double radius = stop == null ? DimensionCutTargets.RADIUS : stop.radius();
        Set<UUID> audience = new HashSet<>();
        for (ServerPlayer viewer : player.serverLevel().players()) {
            if (!viewer.isRemoved() && viewer.isAlive() && !viewer.isSpectator() && !viewer.hasDisconnected()
                    && center.distanceToSqr(viewer.position()) <= radius * radius) audience.add(viewer.getUUID());
        }
        return Set.copyOf(audience);
    }

    private static boolean validTarget(ActiveCut cut, CombatTargets.Target target) {
        if (cut.level.getEntity(target.core().getUUID()) != target.core()
                || target.core() instanceof ServerPlayer player && player.hasDisconnected()
                || target.struck() instanceof PartEntity<?> part && !cut.level.getPartEntities().contains(part)
                || !(target.struck() instanceof PartEntity<?>) && cut.level.getEntity(target.struck().getUUID()) != target.struck()
                || !CombatTargets.legal(cut.player, target.struck(), target.core())) return false;
        if (cut.confirmed && (CombatStatus.hasActionSession(target.core())
                || EntityFreezeManager.sources(target.core()).stream().anyMatch(id -> !id.equals(cut.source) && !id.equals(cut.instanceId))
                || !insideVolume(cut, target.struck()))) return false;
        var resolved = ForcedHealthDamage.resolve(target.struck());
        return resolved != null && resolved.core() == target.core();
    }

    /** The exact scheduled permission event can pass the actor's own performance freeze once. */
    public static boolean consumeAttackPermit(Entity actor, Entity struck) {
        HitScope scope = HIT.get();
        if (scope == null || !scope.attackPermit || scope.cut.player != actor || scope.target.struck() != struck || !valid(scope.cut)) return false;
        scope.attackPermit = false;
        return true;
    }

    public static boolean isResolution(DamageSource source, Entity target) {
        var scope = HIT.get();
        return scope != null && scope.source == source && source.is(CombatDamageSources.DIMENSION_CUT)
                && scope.cut.timeline.stage() == DimensionCutSession.Stage.RESOLVING
                && (target == scope.target.struck() || target == scope.target.core());
    }

    public static boolean permitsDamage(DamageSource source, Entity target) {
        HitScope scope = HIT.get();
        if (scope == null || !scope.damagePermit || scope.source != source || !source.is(CombatDamageSources.DIMENSION_CUT)
                || scope.cut.timeline.stage() != DimensionCutSession.Stage.RESOLVING
                || target != scope.target.struck() && target != scope.target.core() || !valid(scope.cut)) return false;
        scope.damagePermit = false;
        return true;
    }

    private static void hurt(ActiveCut cut, CombatTargets.Target target) {
        DamageSource source = CombatDamageSources.dimensionCut(cut.player);
        HitScope previous = HIT.get();
        HIT.set(new HitScope(cut, target, source));
        try {
            if (CommonHooks.onPlayerAttackTarget(cut.player, target.struck()) && valid(cut) && validTarget(cut, target))
                {
                var resolved=ForcedHealthDamage.resolve(target.struck());
                if(resolved==null || resolved.core()!=target.core() || DefenseProtection.immuneTo(target.core(),source)
                    || target.core() instanceof ServerPlayer defender && ParryManager.interceptLive(defender,source)) return;
                boolean perfect=cut.timeline.branch()==DimensionCutSession.Branch.PERFECT;
                try(var hit=dev.combatprototype.attack.CombatHitScope.open(target.core(),source,perfect)){
                    var direct = perfect ? ForcedHealthDamage.prepare(ForcedHealthDamage.Reason.PERFECT_DIMENSION_CUT,
                            cut.execution, cut.player, target.struck(), source, hit) : null;
                    float nativeAmount = perfect ? cut.stats.sword(8) : cut.stats.sword(4) + cut.stats.direct(1);
                    if (direct != null) nativeAmount = direct.limitNative(nativeAmount);
                    if (nativeAmount > 0 && validTarget(cut, target) && valid(cut)) hit.hurtSkill(target.struck(), nativeAmount);
                    if (direct != null && validTarget(cut, target) && valid(cut)) direct.finish(cut.stats.direct(1.5));
                }
            }
        } finally {
            if (previous == null) HIT.remove(); else HIT.set(previous);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ServerTickEvent.Post event) {
        for (ActiveCut cut : new ArrayList<>(ACTIVE.values())) {
            try {
                if (!valid(cut) || !cut.timeline.advance(ParryManager.clock(cut.player), true)) { end(cut); continue; }
                if (cut.timeline.stage() == DimensionCutSession.Stage.CHARGING) {
                    if (ParryManager.clock(cut.player) - cut.lastKeepAlive >= 30) { end(cut, "heartbeat_timeout"); continue; }
                    syncCharge(cut);
                }
                if (cut.timeline.resolve(ParryManager.clock(cut.player), true, () -> valid(cut),
                        target -> validTarget(cut, target), target -> hurt(cut, target))) {
                    if (cut.timeline.branch() == DimensionCutSession.Branch.PERFECT) {
                        settlePerfect(cut);
                        continue;
                    }
                    sync(cut, DimensionCutStatePayload.CUT_RESOLVE, "resolved");
                }
                if (!cut.timeline.performing() && cut.timeline.stage() != DimensionCutSession.Stage.CHARGING) end(cut);
            } catch (RuntimeException error) {
                LOGGER.error("Dimension cut tick failed for {}", cut.player.getUUID(), error);
                AbilityTransactions.fail(cut.execution, error);
                end(cut);
            }
        }
    }

    private static void end(ActiveCut cut) {
        end(cut, cut.timeline.stage() == DimensionCutSession.Stage.COMPLETE ? "complete" : "cancelled");
    }

    private static void settlePerfect(ActiveCut cut) {
        if (!ACTIVE.remove(cut.player.getUUID(), cut)) return;
        TimeStopManager.withRangeExitCleanup(cut.player, cut.execution, () -> {
            try {
                releaseFreeze(cut);
                // Health and both owned freezes are settled before publishing the one terminal milestone.
                sync(cut, DimensionCutStatePayload.CUT_RESOLVE, "resolved");
            } finally { finishExecution(cut); }
        });
    }

    private static void end(ActiveCut cut, String reason) {
        if (!ACTIVE.remove(cut.player.getUUID(), cut)) return;
        TimeStopManager.withRangeExitCleanup(cut.player, cut.execution, () -> {
            try {
                cut.timeline.cancel();
                releaseFreeze(cut);
                sync(cut, cut.timeline.branch() == DimensionCutSession.Branch.NONE
                        ? DimensionCutStatePayload.CHARGE_CANCEL : DimensionCutStatePayload.CUT_END, reason);
                if (cut.timeline.branch() == DimensionCutSession.Branch.PERFECT)
                    sync(cut, DimensionCutStatePayload.CAMERA_STOP, reason);
            } finally { finishExecution(cut); }
        });
    }

    private static void finishExecution(ActiveCut cut) {
        try {
            if (cut.confirmed && cut.execution != null && cut.execution.benefited()) UltimateCooldown.startShared(cut.player);
        } finally { AbilityTransactions.finish(cut.execution); }
    }

    private static void releaseFreeze(ActiveCut cut) {
        try {
            if (cut.holdReserved) TimeStopManager.endDimensionCut(cut.player, cut.source, cut.instanceId);
        } finally {
            try { EntityFreezeManager.removeSource(cut.player, cut.instanceId); }
            finally {
                for (var target : cut.targetHolds) EntityFreezeManager.removeSource(target, cut.instanceId);
                cut.targetHolds.clear();
            }
        }
    }

    private static Set<UUID> participants(ActiveCut cut) {
        Set<UUID> recipients = new HashSet<>();
        recipients.add(cut.player.getUUID());
        for (LivingEntity target : cut.targetHolds) {
            if (target instanceof ServerPlayer) recipients.add(target.getUUID());
        }
        return Set.copyOf(recipients);
    }

    public static boolean ownsRangeExitPerformance(ServerPlayer player, UUID source, AbilityTransaction.Execution execution) {
        var cut = ACTIVE.get(player.getUUID());
        return cut != null && cut.player == player && cut.level == player.serverLevel() && cut.confirmed && cut.holdReserved && !cut.sourceDetached
                && cut.execution == execution && source.equals(cut.source) && cut.timeline.performing()
                && EntityFreezeManager.sources(player).equals(Set.of(cut.instanceId))
                && AbilityTransactions.ownsExecution(player, execution, Ability.DIMENSION_CUT);
    }

    /** Called synchronously by every natural/forced source end, including while charging. */
    public static void timeStopEnded(ServerPlayer player, UUID source) {
        timeStopEnded(player, source, false);
    }

    public static void timeStopEnded(ServerPlayer player, UUID source, boolean leftRange) {
        ActiveCut cut = ACTIVE.get(player.getUUID());
        if (cut == null || cut.player != player || !source.equals(cut.source)) return;
        if (leftRange && cut.execution != null && cut.timeline.performing()
                && EntityFreezeManager.hasSource(player, cut.instanceId)) {
            cut.sourceDetached = true;
            if (cut.confirmed) {
                var participants = participants(cut);
                Set<UUID> released = new HashSet<>(cut.viewers);
                released.removeAll(participants);
                if (!released.isEmpty()) sync(cut, DimensionCutStatePayload.CAMERA_STOP, "range_exit", released);
                cut.viewers = participants;
            }
        } else end(cut);
    }

    private static void cancelActor(Entity entity) {
        ActiveCut cut = ACTIVE.get(entity.getUUID());
        if (cut != null && cut.player == entity) end(cut);
    }

    @SubscribeEvent public static void left(EntityLeaveLevelEvent event) { cancelActor(event.getEntity()); }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void died(LivingDeathEvent event) {
        if (!event.isCanceled()) cancelActor(event.getEntity());
    }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void teleport(EntityTeleportEvent event) {
        if (!event.isCanceled()) cancelActor(event.getEntity());
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        cancelActor(event.getEntity());
        LAST_TOKENS.remove(event.getEntity().getUUID());
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { cancelActor(event.getEntity()); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) { cancelActor(event.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone event) { cancelActor(event.getOriginal()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        for (ActiveCut cut : new ArrayList<>(ACTIVE.values())) end(cut);
        LAST_TOKENS.clear();
    }

    private DimensionCutManager() {}
}
