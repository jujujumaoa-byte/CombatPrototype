package dev.combatprototype.dimensioncut;

import dev.combatprototype.defense.BodyslamManager;
import dev.combatprototype.ultimate.UltimateCooldown;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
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
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.network.DimensionCutInputPayload;
import dev.combatprototype.network.DimensionCutStatePayload;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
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

/** Independent own-time-stop sword session. Input adapters must call these APIs on the server thread. */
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
        final long inputEpoch;
        final int slot;
        final ItemStack sword;
        final DimensionCutSession<CombatTargets.Target> timeline;
        Vec3 origin;
        dev.combatprototype.attack.PveDamage.Snapshot stats;
        float yaw;
        float pitch;
        boolean holdReserved;
        boolean fullSent;
        long lastKeepAlive;
        long lastProgress = -1;
        int sequence;
        Set<UUID> viewers = Set.of();

        ActiveCut(ServerPlayer player, long token, UUID source) {
            this.player = player;
            this.token = token;
            this.source = source;
            level = player.serverLevel();
            started = ParryManager.clock(player);
            inputEpoch = ParryClockSync.epoch(player);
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
                cut.timeline.performanceEnds(), cut.origin, cut.yaw, cut.pitch, cut.timeline.audience(), cut.timeline.targets().size());
    }

    public static boolean isActorActive(Entity actor) {
        if (actor.level().isClientSide) return false;
        ActiveCut cut = ACTIVE.get(actor.getUUID());
        return cut != null && cut.player == actor && cut.timeline.performing();
    }

    public static boolean start(ServerPlayer player, long token) {
        if (token <= LAST_TOKENS.getOrDefault(player.getUUID(), 0L)) return false;
        LAST_TOKENS.put(player.getUUID(), token);
        if (AttackWindup.committed(player) || BodyslamManager.isBusy(player)
                || UltimateCooldown.remaining(player, UltimateCooldown.Kind.DIMENSION_CUT) > 0) return false;
        ActiveCut previous = ACTIVE.get(player.getUUID());
        if (previous != null) {
            if (previous.player == player && previous.timeline.performing()) return false;
            end(previous);
        }
        if (!player.isShiftKeyDown() || !ChargeControl.validPosture(player) || player.isRemoved() || player.hasDisconnected()
                || StunManager.isStunned(player) || CombatStatus.blocksActions(player)
                || player.containerMenu != player.inventoryMenu || ChargeManager.isCharging(player) || SwordSlashHandler.isSlashing(player)
                || WeaponClassifier.classify(player.getMainHandItem()) != ChargeKind.SWORD) return false;
        TimeStopManager.Snapshot stop = TimeStopManager.snapshot(player);
        if (stop == null) return false;
        ActiveCut cut = new ActiveCut(player, token, stop.source());
        ACTIVE.put(player.getUUID(), cut);
        sync(cut, DimensionCutStatePayload.CHARGE_START, "start");
        return true;
    }

    /** Clock metadata rejects stale input but never backdates the authoritative release tick. */
    public static void handle(ServerPlayer player, DimensionCutInputPayload input) {
        if (input.token() <= 0 || input.action() < DimensionCutInputPayload.START || input.action() > DimensionCutInputPayload.KEEP_ALIVE
                || player.connection == null || !player.connection.hasChannel(DimensionCutStatePayload.TYPE)) return;
        long now = ParryManager.clock(player);
        ActiveCut cut = matching(player, input.token());
        boolean clockValid = (!ParryClockSync.ready(player) || input.clockEpoch() == ParryClockSync.epoch(player))
                && (input.clockEpoch() == 0 || input.clockEpoch() == ParryClockSync.epoch(player))
                && (cut == null || cut.inputEpoch == ParryClockSync.epoch(player))
                && ParryClockSync.doubleTapTick(player, input.clockEpoch(), input.clientTick(), now).isPresent();
        if (!clockValid) {
            if (cut != null) end(cut, "stale_input");
            if (input.action() == DimensionCutInputPayload.START) reject(player, input.token());
            return;
        }
        switch (input.action()) {
            case DimensionCutInputPayload.START -> {
                if (cut == null && !start(player, input.token())) reject(player, input.token());
            }
            case DimensionCutInputPayload.RELEASE -> release(player, input.token());
            case DimensionCutInputPayload.CANCEL -> cancel(player, input.token());
            case DimensionCutInputPayload.KEEP_ALIVE -> keepAlive(player, input.token());
            default -> { }
        }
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
        if (cut == null || cut.timeline.stage() != DimensionCutSession.Stage.CHARGING) return false;
        try {
            if (!valid(cut)) { end(cut); return false; }
            if (!cut.timeline.advance(ParryManager.clock(player), true) || cut.timeline.firstFullTick() < 0) {
                end(cut);
                return false;
            }
            syncCharge(cut);
            cut.origin = player.position();
            cut.yaw = CombatAim.yaw(player);
            cut.pitch = CombatAim.pitch(player);
            List<CombatTargets.Target> targets = targets(cut);
            Set<UUID> audience = audience(player);
            // Candidate/adaptor callbacks may end or replace the source. Revalidate before reserving it.
            if (!valid(cut) || cut.timeline.release(ParryManager.clock(player), true, targets, audience)
                    == DimensionCutSession.Branch.NONE) { end(cut); return false; }
            if (!TimeStopManager.beginDimensionCut(player, cut.source, cut.instanceId, cut.timeline.durationTicks())) {
                end(cut);
                return false;
            }
            cut.holdReserved = true;
            // Reuse source-owned control for fixed position/yaw, item-use gates and movement packets.
            // Removing this instance's source never thaws an unrelated freeze.
            if (!EntityFreezeManager.addSource(player, cut.instanceId) || !valid(cut)) {
                end(cut);
                return false;
            }
            cut.viewers = cut.timeline.audience();
            cut.stats=dev.combatprototype.attack.PveDamage.snapshot(player);
            UltimateCooldown.start(player, UltimateCooldown.Kind.DIMENSION_CUT);
            sync(cut, DimensionCutStatePayload.CUT_START, "release");
            return true;
        } catch (RuntimeException error) {
            LOGGER.error("Dimension cut release failed for {}", player.getUUID(), error);
            end(cut);
            return false;
        }
    }

    public static void cancel(ServerPlayer player, long token) {
        ActiveCut cut = matching(player, token);
        if (cut != null) end(cut);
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
        long phaseStart = cut.timeline.performanceStarted() >= 0 ? cut.timeline.performanceStarted() : cut.started;
        int duration = cut.timeline.branch() == DimensionCutSession.Branch.NONE ? DimensionCutSession.CHARGE_TICKS : cut.timeline.durationTicks();
        int elapsed = (int) Math.clamp(ParryManager.clock(cut.player) - phaseStart, 0, Integer.MAX_VALUE);
        if (cut.timeline.branch() != DimensionCutSession.Branch.NONE) elapsed = Math.min(elapsed, duration);
        int sequence = ++cut.sequence;
        Set<UUID> recipients = new HashSet<>(cut.viewers);
        recipients.add(cut.player.getUUID());
        for (UUID viewerId : recipients) {
            ServerPlayer viewer = cut.player.getServer().getPlayerList().getPlayer(viewerId);
            if (viewer == null || viewer.hasDisconnected() || viewer.connection == null
                    || !viewer.connection.hasChannel(DimensionCutStatePayload.TYPE)) continue;
            var payload = new DimensionCutStatePayload(cut.instanceId, cut.player.getId(), cut.player.getUUID(),
                    cut.level.dimension().location(), cut.source, cut.token, sequence, stage, (byte) cut.timeline.branch().ordinal(),
                    cut.started, phaseStart, elapsed, duration, cut.origin, cut.yaw, cut.pitch, (float) DimensionCutTargets.RADIUS,
                    (cut.stats==null?0:cut.timeline.branch().damage(cut.stats)), cut.viewers.contains(viewerId), DimensionCutStatePayload.ORBIT_SPEC, reason);
            send(viewer, payload);
        }
    }

    private static void reject(ServerPlayer player, long token) {
        long now = ParryManager.clock(player);
        send(player, new DimensionCutStatePayload(DimensionCutStatePayload.NO_INSTANCE, player.getId(), player.getUUID(),
                player.level().dimension().location(), DimensionCutStatePayload.NO_INSTANCE, token, 1,
                DimensionCutStatePayload.CHARGE_CANCEL, DimensionCutStatePayload.NONE, now, now, 0,
                DimensionCutSession.CHARGE_TICKS, player.position(), player.getYRot(), player.getXRot(),
                (float) DimensionCutTargets.RADIUS, 0, false, DimensionCutStatePayload.ORBIT_SPEC, "rejected"));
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
            return cut.holdReserved && EntityFreezeManager.hasSource(player, cut.instanceId)
                    && EntityFreezeManager.sources(player).size() == 1
                    && TimeStopManager.dimensionCutActive(player, cut.source, cut.instanceId);
        }
        return cut.timeline.stage() == DimensionCutSession.Stage.CHARGING && !EntityFreezeManager.isFrozen(player)
                && cut.source.equals(TimeStopManager.sourceId(player));
    }

    private static List<CombatTargets.Target> targets(ActiveCut cut) {
        double radius = DimensionCutTargets.RADIUS;
        Vec3 origin = cut.origin;
        AABB search = new AABB(origin.x - radius, origin.y - radius, origin.z - radius,
                origin.x + radius, origin.y + radius, origin.z + radius).inflate(1.0E-7);
        var selected = new DimensionCutTargets<CombatTargets.Target>();
        for (Entity struck : cut.level.getEntities(cut.player, search, entity -> !entity.isRemoved() && !entity.isSpectator())) {
            AABB box = struck.getBoundingBox();
            if (!DimensionCutTargets.intersects(origin.x, origin.y, origin.z,
                    new SlashVolume.Bounds(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ))) continue;
            var resolved = ForcedHealthDamage.resolve(struck);
            if (resolved == null || !CombatTargets.legal(cut.player, struck, resolved.core())) continue;
            selected.add(resolved.core().getUUID(), new CombatTargets.Target(struck, resolved.core()), struck instanceof PartEntity<?>);
        }
        return selected.snapshot();
    }

    private static Set<UUID> audience(ServerPlayer player) {
        TimeStopManager.Snapshot stop = TimeStopManager.snapshot(player);
        if (stop == null) return Set.of();
        Set<UUID> audience = new HashSet<>();
        for (ServerPlayer viewer : player.serverLevel().players()) {
            if (!viewer.isRemoved() && viewer.isAlive() && !viewer.isSpectator() && !viewer.hasDisconnected()
                    && stop.center().distanceToSqr(viewer.position()) <= stop.radius() * stop.radius()) audience.add(viewer.getUUID());
        }
        return Set.copyOf(audience);
    }

    private static boolean validTarget(ActiveCut cut, CombatTargets.Target target) {
        if (cut.level.getEntity(target.core().getUUID()) != target.core()
                || target.struck() instanceof PartEntity<?> part && !cut.level.getPartEntities().contains(part)
                || !(target.struck() instanceof PartEntity<?>) && cut.level.getEntity(target.struck().getUUID()) != target.struck()
                || !CombatTargets.legal(cut.player, target.struck(), target.core())) return false;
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
                if(resolved==null || resolved.core()!=target.core() || dev.combatprototype.defense.DefenseProtection.immuneTo(target.core(),source)
                    || target.core() instanceof ServerPlayer defender && ParryManager.interceptLive(defender,source)) return;
                boolean perfect=cut.timeline.branch()==DimensionCutSession.Branch.PERFECT;
                try(var hit=dev.combatprototype.attack.CombatHitScope.open(target.core(),source,true)){
                    target.struck().hurt(source,cut.stats.sword(perfect?8:4));
                    if(valid(cut) && validTarget(cut,target)) ForcedHealthDamage.finishMixed(cut.player,resolved,source,hit,cut.stats.direct(perfect?1.5:1));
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
                end(cut);
            }
        }
    }

    private static void end(ActiveCut cut) {
        end(cut, cut.timeline.stage() == DimensionCutSession.Stage.COMPLETE ? "complete" : "cancelled");
    }

    private static void settlePerfect(ActiveCut cut) {
        if (!ACTIVE.remove(cut.player.getUUID(), cut)) return;
        releaseFreeze(cut);
        // Health and both owned freezes are settled before publishing the one terminal milestone.
        sync(cut, DimensionCutStatePayload.CUT_RESOLVE, "resolved");
    }

    private static void end(ActiveCut cut, String reason) {
        if (!ACTIVE.remove(cut.player.getUUID(), cut)) return;
        sync(cut, cut.timeline.branch() == DimensionCutSession.Branch.NONE
                ? DimensionCutStatePayload.CHARGE_CANCEL : DimensionCutStatePayload.CUT_END, reason);
        if (cut.timeline.branch() == DimensionCutSession.Branch.PERFECT)
            sync(cut, DimensionCutStatePayload.CAMERA_STOP, reason);
        cut.timeline.cancel();
        releaseFreeze(cut);
    }

    private static void releaseFreeze(ActiveCut cut) {
        try {
            if (cut.holdReserved) TimeStopManager.endDimensionCut(cut.player, cut.source, cut.instanceId);
        } finally {
            EntityFreezeManager.removeSource(cut.player, cut.instanceId);
        }
    }

    /** Called synchronously by every natural/forced source end, including while charging. */
    public static void timeStopEnded(ServerPlayer player, UUID source) {
        ActiveCut cut = ACTIVE.get(player.getUUID());
        if (cut != null && cut.player == player && cut.source.equals(source)) end(cut);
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
