package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.ability.Ability;
import dev.combatprototype.ability.AbilityRequest;
import dev.combatprototype.ability.AbilityTransaction;
import dev.combatprototype.ability.AbilityTransactions;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.aim.CombatFacing;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.input.DerivedActions;
import dev.combatprototype.input.DerivedTap;
import dev.combatprototype.network.DerivedSkillStatePayload;
import dev.combatprototype.network.CombatFacingPayload;
import dev.combatprototype.network.DerivedSkillSync;
import dev.combatprototype.network.DomainVisualPayload;
import dev.combatprototype.network.DomainVisualPayload.Phase;
import dev.combatprototype.ultimate.LongCooldownLedger;
import dev.combatprototype.ultimate.LongCooldownLedger.Kind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.entity.EntityInvulnerabilityCheckEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingExperienceDropEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class DomainSkills {
    public static final int VOID_RADIUS = 10, VOID_WINDUP = 4, VOID_STUN = 100, VOID_CD = LongCooldownLedger.VOID_TICKS;
    public static final int RADIUS = 15, GARDEN_TICKS = 300, GARDEN_CD = LongCooldownLedger.GARDEN_TICKS, POISON_TICKS = 200;
    private static final int POISON_AMPLIFIER = 254;
    private static final String WARDEN_MARKER = "combatprototype:garden_warden";
    private static final Map<UUID, VoidCast> VOIDS = new HashMap<>();
    private static final List<VoidMark> VOID_MARKS = new ArrayList<>();
    private static final Map<UUID, Garden> GARDENS = new HashMap<>();
    private static final Map<UUID, Garden> CONTESTANTS = new HashMap<>();
    private static final Map<UUID, Garden> WARDENS = new HashMap<>();
    public static Predicate<Entity> clientHidden = ignored -> false;
    public static Function<Entity, GardenShell> clientGardenShell = ignored -> null;

    private static final class VoidCast {
        final ServerPlayer caster;
        final ServerLevel level;
        final UUID phase, id = UUID.randomUUID();
        final Vec3 origin, look;
        final long due;
        final AbilityTransaction.Execution execution;
        CombatFacingPayload facing;
        long expandedUntil = -1;

        VoidCast(ServerPlayer caster, UUID phase, long now, AbilityTransaction.Execution execution) {
            this.caster = caster;
            this.phase = phase;
            this.execution = execution;
            level = caster.serverLevel();
            origin = caster.position();
            look = CombatAim.look(caster);
            due = now + VOID_WINDUP;
        }

        DomainVisualPayload visual(Phase stage, Vec3 center, long start, long end, Entity actor) {
            Vec3 focus = stage == Phase.VOID_EXPAND ? center.add(0, caster.getEyeHeight(), 0)
                    .add(look.scale(3.4)) : actor.position();
            return new DomainVisualPayload(id, caster.getUUID(), level.dimension().location(), stage, center,
                    VOID_RADIUS, actor.getUUID(), actor.getId(), focus, start, end, 1);
        }
    }

    private record VoidMark(VoidCast cast, Vec3 center, LivingEntity target, StunManager.ControlLease lease,
                            long started, Set<ServerPlayer> viewers) {
        boolean update(long now, boolean sampleViewers) {
            int remaining = lease.remainingTicks();
            if (remaining == 0 || target.level() != cast.level || target.isRemoved() || !target.isAlive()) {
                var message = cast.visual(Phase.VOID_TARGET_END, center, now, now + 6, target);
                for (var player : viewers) if (player.level() == cast.level) DomainVisualPayload.send(player, message);
                return true;
            }
            if (sampleViewers) {
                viewers.removeIf(viewer -> viewer.isRemoved() || viewer.level() != cast.level);
                for (var viewer : cast.level.players()) {
                    if (viewer == target || viewer.distanceToSqr(target) <= 64 * 64) {
                        if (viewers.add(viewer)) DomainVisualPayload.send(viewer,
                                cast.visual(Phase.VOID_TARGET, center, started, now + remaining, target));
                    }
                }
            }
            return false;
        }
    }
    private static final class Garden {
        final UUID id = UUID.randomUUID();
        final ServerPlayer caster;
        final ServerLevel level;
        final UUID stop;
        final long buildStart;
        final long deadline;
        final Vec3 center;
        final GardenShell shell;
        final CombatTargets.Target target;
        final GrabOwnership reservation;
        final List<ChunkPos> chunks;
        final Set<ServerPlayer> observers = new HashSet<>();
        final Map<UUID, Long> repulseRetry = new HashMap<>();
        int checked;
        boolean active;
        long start, end;
        final dev.combatprototype.attack.PveDamage.Snapshot stats;
        Warden warden;
        Vec3 summonPoint, lastLegal;
        GardenAggro aggro;
        MobEffectInstance poison;
        CombatFacingPayload facing;
        AbilityTransaction.Execution execution;
        Garden(ServerPlayer caster, TimeStopManager.Snapshot stop, CombatTargets.Target target, GrabOwnership reservation) {
            this.caster = caster;
            level = caster.serverLevel();
            stats=dev.combatprototype.attack.PveDamage.snapshot(caster);
            this.stop = stop == null ? null : stop.source();
            buildStart = ParryManager.clock(caster);
            deadline = stop == null ? Long.MAX_VALUE : buildStart + stop.remainingTicks();
            center = caster.position();
            shell = new GardenShell(center, RADIUS);
            this.target = target;
            this.reservation = reservation;
            chunks = chunks(center, RADIUS);
        }
        DerivedSkillStatePayload payload(boolean show) {
            return new DerivedSkillStatePayload(DerivedSkillStatePayload.GARDEN, show, id, caster.getUUID(),
                    level.dimension().location(), center, RADIUS, start, end);
        }
        DomainVisualPayload visual(Phase stage, long from, long to) {
            Entity actor = warden == null ? caster : warden;
            return new DomainVisualPayload(id, caster.getUUID(), level.dimension().location(), stage, center,
                    RADIUS, actor.getUUID(), actor.getId(), summonPoint == null ? center : summonPoint,
                    from, to, (float) checked / (chunks.size() + 1));
        }
        void syncContestant(boolean active) {
            if (target.core() instanceof ServerPlayer player) {
                DerivedSkillSync.send(player, new DerivedSkillStatePayload(DerivedSkillStatePayload.GARDEN_CONTESTANT,
                        active, id, player.getUUID(), level.dimension().location(), center, RADIUS, start, end));
            }
        }
        boolean alive() {
            return caster.isAlive() && !caster.isRemoved() && !caster.isSpectator() && caster.level() == level
                    && target.core().isAlive() && !target.core().isRemoved() && target.core().level() == level;
        }
    }

    private static boolean canCast(ServerPlayer player) {
        return ChargeControl.validPosture(player) && !player.isRemoved() && player.getMainHandItem().isEmpty()
                && player.containerMenu == player.inventoryMenu && !StunManager.isStunned(player) && !EntityFreezeManager.isFrozen(player);
    }
    private static boolean phase(ServerPlayer caster, UUID source) {
        var current = EvasiveEffects.snapshot(caster);
        return current != null && current.outcome() == ParryOutcome.PHASE && current.source().equals(source);
    }
    public static boolean isCasting(Entity entity) {
        if (entity.level().isClientSide) return false;
        var cast = VOIDS.get(entity.getUUID());
        var garden = GARDENS.get(entity.getUUID());
        return cast != null && cast.caster == entity && cast.expandedUntil < 0
                || garden != null && garden.caster == entity && !garden.active;
    }
    public static boolean hidden(Entity entity) {
        if (entity.level().isClientSide) return clientHidden.test(entity);
        var garden = GARDENS.get(entity.getUUID());
        return garden != null && garden.caster == entity && garden.active && garden.alive();
    }

    /** Server executor for a confirmed direct Void input. */
    public static boolean beginVoidDirect(ServerPlayer caster) {
        if (!DerivedActions.reserve(caster)) return false;
        try { return beginVoid(caster, null); }
        finally { DerivedActions.release(caster); }
    }

    static boolean beginVoid(ServerPlayer caster, UUID source) {
        long now = ParryManager.clock(caster);
        if (!canCast(caster) || CombatStatus.hasActionSession(caster) || VOIDS.containsKey(caster.getUUID())
                || CombatStatus.isOrdinaryPhased(caster) || AttackWindup.committed(caster)
                || (source == null ? EvasiveEffects.isPhased(caster) || TimeStopManager.isOwnerActive(caster) : !phase(caster, source))
                || voidCooldown(caster) > 0) return false;
        var parent = EvasiveEffects.phaseExecution(caster, source);
        AbilityTransaction.Execution execution = null;
        if (source == null || EvasiveEffects.isPerfectPhased(caster) || BuiltinDefenseEffects.isLivePlayer(caster)) {
            if (source != null && parent == null) return false;
            execution = AbilityTransactions.commit(source == null
                    ? AbilityRequest.direct(caster, Ability.VOID_DOMAIN, true)
                    : AbilityRequest.derived(caster, Ability.VOID_DOMAIN, parent, true));
            if (execution == null) return false;
        }
        try {
            var cast = new VoidCast(caster, source, now, execution);
            VOIDS.put(caster.getUUID(), cast);
            AbilityTransactions.onAbort(execution, () -> cancelVoid(cast, ParryManager.clock(caster)));
            cast.facing = CombatFacing.begin(caster, CombatAim.current(caster), VOID_WINDUP + 4);
            AttackWindup.cancelForDerived(caster);
            ChargeManager.cancel(caster);
            near(cast, cast.visual(Phase.VOID_WINDUP, cast.origin, now, cast.due, caster));
            return true;
        } catch (RuntimeException | Error error) {
            AbilityTransactions.fail(execution, error);
            var cast = VOIDS.get(caster.getUUID());
            if (cast != null && cast.caster == caster && cast.execution == execution) cancelVoid(cast, now);
            throw error;
        }
    }
    private static void step(VoidCast cast, long now) {
        var p = cast.caster;
        if (cast.expandedUntil >= 0) {
            if (!p.isAlive() || p.isRemoved() || p.level() != cast.level || now >= cast.expandedUntil
                    && VOID_MARKS.stream().noneMatch(mark -> mark.cast == cast && mark.lease.remainingTicks() > 0))
                cancelVoid(cast, now);
            return;
        }
        if (!canCast(p) || p.level() != cast.level || cast.phase != null && !phase(p, cast.phase)) {
            cancelVoid(cast, now);
            return;
        }
        if (now < cast.due) return;
        if (cast.execution == null) ParryManager.derivedStarted(p, cast.phase, ParryCost.VOID);
        cast.expandedUntil = now + VOID_STUN;
        Vec3 center = p.position();
        var source = p.damageSources().playerAttack(p);
        near(cast, cast.visual(Phase.VOID_EXPAND, center, now, now + VOID_STUN, p));
        for (var target : DerivedTargets.sphere(p, center, VOID_RADIUS)) {
            if (VOIDS.get(p.getUUID()) != cast || !canCast(p) || cast.phase != null && !phase(p, cast.phase)) break;
            if (!DerivedPermission.allowed(p, target) || !DerivedPermission.permitsControl(target, source)) continue;
            if (VOIDS.get(p.getUUID()) != cast || !canCast(p) || cast.phase != null && !phase(p, cast.phase)) break;
            var lease = StunManager.holdForKeepingImpulse(target.core(), VOID_STUN);
            if (lease != null) {
                if (VOIDS.get(p.getUUID()) != cast || !CombatTargets.legal(p, target.struck(), target.core())) {
                    lease.close();
                    continue;
                }
                var mark = new VoidMark(cast, center, target.core(), lease, now, new HashSet<>());
                VOID_MARKS.add(mark);
                AbilityTransactions.benefit(cast.execution);
                mark.update(now, true);
            }
        }
    }

    private static void near(VoidCast cast, DomainVisualPayload state) {
        for (var viewer : cast.level.players()) {
            if (viewer == cast.caster || viewer.distanceToSqr(state.center()) <= 64 * 64)
                DomainVisualPayload.send(viewer, state);
        }
    }

    private static void cancelVoid(VoidCast cast, long now) {
        if (!VOIDS.remove(cast.caster.getUUID(), cast)) return;
        try {
            if (cast.expandedUntil >= 0) LongCooldownLedger.start(cast.caster, Kind.VOID);
            for (var mark : new ArrayList<>(VOID_MARKS)) {
                if (mark.cast != cast) continue;
                VOID_MARKS.remove(mark);
                try {
                    mark.lease.close();
                    mark.update(now, false);
                } catch (RuntimeException error) {
                    com.mojang.logging.LogUtils.getLogger().error("Void domain {} failed to release {}", cast.id, mark.target.getUUID(), error);
                }
            }
            CombatFacing.end(cast.caster, cast.facing);
            if (cast.expandedUntil < 0) near(cast, cast.visual(Phase.VOID_CANCEL, cast.origin, now, now, cast.caster));
        } finally { AbilityTransactions.finish(cast.execution); }
    }

    /** Server executor for a confirmed direct Garden input. */
    public static boolean beginGardenDirect(ServerPlayer caster) {
        if (!DerivedActions.reserve(caster)) return false;
        try { return beginGarden(caster, null); }
        finally { DerivedActions.release(caster); }
    }

    private static boolean canBeginGarden(ServerPlayer caster, UUID source) {
        return canCast(caster) && !CombatStatus.blocksActions(caster) && !AttackWindup.committed(caster)
                && !GARDENS.containsKey(caster.getUUID())
                && gardenCooldown(caster) == 0
                && java.util.Objects.equals(source, TimeStopManager.sourceId(caster));
    }

    static boolean beginGarden(ServerPlayer caster, UUID source) {
        if (!canBeginGarden(caster, source)) return false;
        var stop = TimeStopManager.snapshot(caster);
        if (!java.util.Objects.equals(source, stop == null ? null : stop.source())) return false;
        var target = DerivedTargets.aimedBody(caster, 10);
        if (target == null || !gardenTarget(caster, target, source) || CONTESTANTS.containsKey(target.core().getUUID())) return false;
        var hand = new DerivedTap(caster, caster.getUUID(), 0, 0);
        var casterStart = caster.position();
        var targetStart = target.core().position();
        if (!DerivedPermission.allowed(caster, target) || !canBeginGarden(caster, source) || !hand.equipmentMatches(caster)
                || !gardenTarget(caster, target, source) || CONTESTANTS.containsKey(target.core().getUUID())
                || !caster.position().equals(casterStart) || !target.core().position().equals(targetStart)) return false;
        var reservation = GrabOwnership.acquire(target.core());
        if (reservation == null) return false;
        try {
            return beginGarden(caster, source, stop, target, reservation);
        } finally {
            var current = GARDENS.get(caster.getUUID());
            if (current == null || current.reservation != reservation) reservation.close();
        }
    }

    private static boolean gardenTarget(ServerPlayer caster, CombatTargets.Target target, UUID source) {
        var core = target.core();
        return !isGardenWarden(core) && CombatTargets.legal(caster, target.struck(), core)
                && EntityFreezeManager.sources(core).stream().allMatch(freeze -> freeze.equals(source));
    }

    private static boolean beginGarden(ServerPlayer caster, UUID source, TimeStopManager.Snapshot stop,
                                       CombatTargets.Target target, GrabOwnership reservation) {
        var garden = new Garden(caster, stop, target, reservation);
        if (!withinBorder(garden)) return false;
        try {
            var parent = TimeStopManager.execution(caster, source);
            if (source == null || parent != null || BuiltinDefenseEffects.isLivePlayer(caster)) {
                if (source != null && parent == null) return false;
                garden.execution = AbilityTransactions.commit(source == null
                        ? AbilityRequest.direct(caster, Ability.GARDEN_DOMAIN, true)
                        : AbilityRequest.derived(caster, Ability.GARDEN_DOMAIN, parent, true));
                if (garden.execution == null) return false;
            }
            GARDENS.put(caster.getUUID(), garden);
            CONTESTANTS.put(target.core().getUUID(), garden);
            AbilityTransactions.onAbort(garden.execution, () -> close(garden));
            garden.facing = CombatFacing.begin(caster, CombatAim.current(caster), garden.chunks.size() + 6);
            ChargeManager.cancel(caster);
            viewers(garden, false);
            return true;
        } catch (RuntimeException | Error error) {
            AbilityTransactions.fail(garden.execution, error);
            close(garden);
            throw error;
        }
    }

    private static List<ChunkPos> chunks(Vec3 center, int radius) {
        var result = new ArrayList<ChunkPos>();
        int minX = (int) Math.floor(center.x - radius) >> 4, maxX = (int) Math.floor(center.x + radius) >> 4;
        int minZ = (int) Math.floor(center.z - radius) >> 4, maxZ = (int) Math.floor(center.z + radius) >> 4;
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) result.add(new ChunkPos(x, z));
        return List.copyOf(result);
    }
    private static boolean withinBorder(Garden g) {
        var border = g.level.getWorldBorder();
        return g.center.x - RADIUS >= border.getMinX() && g.center.x + RADIUS <= border.getMaxX()
                && g.center.z - RADIUS >= border.getMinZ() && g.center.z + RADIUS <= border.getMaxZ();
    }
    private static boolean available(Garden g, ChunkPos pos) {
        return g.level.getChunkSource().getChunkNow(pos.x, pos.z) != null;
    }
    private static boolean ownsGarden(Garden g) {
        return GARDENS.get(g.caster.getUUID()) == g && CONTESTANTS.get(g.target.core().getUUID()) == g
                && (g.execution == null || AbilityTransactions.ownsExecution(g.caster, g.execution, Ability.GARDEN_DOMAIN));
    }
    private static boolean preparing(Garden g, long now) {
        return ownsGarden(g) && g.alive() && canCast(g.caster) && now < g.deadline
                && !EvasiveEffects.isPhased(g.caster) && !CombatStatus.isOrdinaryPhased(g.caster)
                && java.util.Objects.equals(g.stop, TimeStopManager.sourceId(g.caster))
                && withinBorder(g) && g.target.core().position().distanceToSqr(g.center) <= RADIUS * RADIUS
                && g.caster.position().distanceToSqr(g.center) <= RADIUS * RADIUS
                && gardenTarget(g.caster, g.target, g.stop) && ownsGarden(g);
    }
    private static void step(Garden g, long now) {
        if (!ownsGarden(g) || !g.alive() || !withinBorder(g)) { close(g); return; }
        if (g.active) {
            if (now >= g.end || g.chunks.stream().anyMatch(pos -> !available(g, pos))) { close(g); return; }
            if (g.poison != null && !EntityFreezeManager.isFrozen(g.caster)) {
                if (now >= g.start + POISON_TICKS || !g.poison.tick(g.caster, () -> {})) g.poison = null;
            }
            if (GARDENS.get(g.caster.getUUID()) != g) return;
            containContestant(g);
            maintainLock(g);
            maintainDuel(g, now);
            repelOthers(g, now);
            if (GARDENS.get(g.caster.getUUID()) == g) viewers(g, false);
            return;
        }
        if (!preparing(g, now)) { close(g); return; }
        viewers(g, false);
        if (g.checked < g.chunks.size()) {
            if (available(g, g.chunks.get(g.checked))) g.checked++;
            else fail(g);
            return;
        }
        if (g.chunks.stream().anyMatch(pos -> !available(g, pos))) { fail(g); return; }
        activate(g, now);
    }

    private static void activate(Garden g, long now) {
        Warden warden = EntityType.WARDEN.create(g.level);
        if (warden == null || !safeSpawn(g, warden)) { fail(g); return; }
        warden.setPersistenceRequired();
        warden.setNoAi(true);
        warden.getPersistentData().putUUID(WARDEN_MARKER, g.id);
        g.warden = warden;
        g.summonPoint = warden.position();
        WARDENS.put(warden.getUUID(), g);
        var casterStart = g.caster.position();
        var targetStart = g.target.core().position();
        if (!g.level.addFreshEntity(warden)) { fail(g); return; }
        if (!preparing(g, now) || !g.caster.position().equals(casterStart) || !g.target.core().position().equals(targetStart)
                || g.chunks.stream().anyMatch(pos -> !available(g, pos))
                || g.stop != null && !TimeStopManager.endForGrab(g.caster, g.stop, ParryCost.STOP_ULTIMATE)) { close(g); return; }
        if (!ownsGarden(g) || !g.alive() || !gardenTarget(g.caster, g.target, null) || warden.isRemoved()) { close(g); return; }
        g.start = now;
        g.end = now + GARDEN_TICKS;
        g.active = true;
        AbilityTransactions.benefit(g.execution);
        containContestant(g);
        g.syncContestant(true);
        g.reservation.close();
        var poison = new MobEffectInstance(MobEffects.POISON, POISON_TICKS, POISON_AMPLIFIER, false, false, false);
        if (net.neoforged.neoforge.common.CommonHooks.canMobEffectBeApplied(g.caster, poison, g.caster)) g.poison = poison;
        warden.setNoAi(false);
        warden.getBrain().setMemoryWithExpiry(MemoryModuleType.DIG_COOLDOWN, Unit.INSTANCE, GARDEN_TICKS + 1);
        warden.increaseAngerAt(g.target.core(), 150, false);
        StunManager.stun(g.target.core(), CombatConfig.GARDEN_ENTRY_STUN_TICKS.get());
        maintainDuel(g, now);
        repelOthers(g, now);
        if (GARDENS.get(g.caster.getUUID()) == g) viewers(g, true);
    }

    private static void fail(Garden garden) {
        AbilityTransactions.fail(garden.execution);
        close(garden);
    }
    private static boolean safeSpawn(Garden g, Warden warden) {
        var anchor = BlockPos.containing(g.target.core().position());
        for (int radius = 3; radius <= 6; radius++) {
            for (int dy : new int[]{0, 1, -1, 2, -2}) for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos block = anchor.relative(dir, radius).above(dy);
                var at = Vec3.atBottomCenterOf(block);
                if (at.distanceToSqr(g.center) >= (RADIUS - 1) * (RADIUS - 1)
                        || g.level.isOutsideBuildHeight(block) || !g.level.hasChunkAt(block) || !g.level.hasChunkAt(block.below())
                        || !g.level.getBlockState(block.below()).isFaceSturdy(g.level, block.below(), Direction.UP)) continue;
                AABB box = warden.getDimensions(warden.getPose()).makeBoundingBox(at);
                if (!g.level.getWorldBorder().isWithinBounds(box) || !g.level.noCollision(warden, box)) continue;
                warden.moveTo(at.x, at.y, at.z, g.caster.getYRot(), 0);
                return true;
            }
        }
        return false;
    }
    private static void containContestant(Garden garden) {
        var target = garden.target.core();
        if (target.isSpectator()) return;
        var body = target.getBoundingBox();
        var current = target.position();
        if (garden.shell.contains(body)) { garden.lastLegal = current; return; }
        Vec3 from = garden.lastLegal == null ? garden.center : garden.lastLegal;
        AABB original = body.move(from.subtract(current));
        if (!garden.shell.contains(original)) return;
        Vec3 destination = from.add(garden.shell.slide(original, current.subtract(from)));
        if (!garden.level.noBlockCollision(target, body.move(destination.subtract(current)))) destination = from;
        if (!garden.level.noBlockCollision(target, body.move(destination.subtract(current)))) return;
        if (target instanceof ServerPlayer player) player.connection.teleport(destination.x, destination.y, destination.z, player.getYRot(), player.getXRot());
        else target.teleportTo(destination.x, destination.y, destination.z);
        target.setDeltaMovement(garden.shell.slide(target.getBoundingBox(), target.getDeltaMovement()));
        target.hurtMarked = true;
        garden.lastLegal = destination;
    }

    private static void maintainLock(Garden g) {
        var warden = g.warden;
        if (warden == null || !warden.isAlive() || warden.isRemoved()) return;
        if (!canWardenTarget(warden, g.target.core())) {
            warden.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            warden.getBrain().eraseMemory(MemoryModuleType.ROAR_TARGET);
            warden.getNavigation().stop();
        } else if (warden.getAngerLevel().isAngry()) {
            var brain = warden.getBrain();
            if (brain.getMemory(MemoryModuleType.ATTACK_TARGET).filter(target -> target != g.target.core()).isPresent())
                brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
        } else {
            warden.increaseAngerAt(g.target.core(), 150, false);
        }
    }

    private static void maintainDuel(Garden g, long now) {
        if (GARDENS.get(g.caster.getUUID()) != g) return;
        if (!g.warden.isAlive() || g.warden.isRemoved() || !canWardenTarget(g.warden, g.target.core())) {
            releaseAggro(g, now);
            return;
        }
        if (g.aggro == null) g.aggro = GardenAggro.create(g.target.core(), g.warden, now);
        if (g.aggro != null) g.aggro.maintain(g.end - now);
    }

    private static void releaseAggro(Garden g, long now) {
        GardenAggro aggro = g.aggro;
        g.aggro = null;
        if (aggro != null) aggro.close(now);
    }

    public static Warden gardenOpponent(Mob mob) {
        if (mob.level().isClientSide) return null;
        Garden g = CONTESTANTS.get(mob.getUUID());
        return g != null && g.target.core() == mob && g.aggro != null && g.aggro.active()
                && canWardenTarget(g.warden, mob) ? g.warden : null;
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void duelTarget(LivingChangeTargetEvent event) {
        if (!(event.getEntity() instanceof Mob mob)) return;
        Warden opponent = gardenOpponent(mob);
        if (opponent != null && event.getNewAboutToBeSetTarget() != opponent) event.setNewAboutToBeSetTarget(opponent);
    }

    private static void repelOthers(Garden g, long now) {
        if (GARDENS.get(g.caster.getUUID()) != g || !g.alive()) return;
        g.repulseRetry.values().removeIf(until -> until <= now);
        var bounds = new AABB(g.center, g.center).inflate(RADIUS);
        for (var entity : g.level.getEntities(g.caster, bounds)) {
            if (GARDENS.get(g.caster.getUUID()) != g || !g.alive()) return;
            if (g.repulseRetry.containsKey(entity.getUUID()) || !eligibleForRepulsion(g, entity)) continue;
            boolean outside = GardenBoundary.repel(entity, g.center, RADIUS,
                    candidate -> GARDENS.get(g.caster.getUUID()) == g && g.alive() && eligibleForRepulsion(g, candidate),
                    box -> avoidsOtherGardens(g, box));
            if (!outside) g.repulseRetry.put(entity.getUUID(), now + 6);
        }
    }

    private static boolean eligibleForRepulsion(Garden g, Entity entity) {
        if (entity.level() != g.level || !entity.isAlive() || entity.isRemoved() || entity.isSpectator() || entity.noPhysics
                || entity.isPassenger() || entity.isVehicle() || entity instanceof HangingEntity || entity instanceof Shulker
                || entity instanceof EnderDragon || entity instanceof PartEntity<?> || entity instanceof EndCrystal
                || !GardenBoundary.intersects(g.center, RADIUS, entity.getBoundingBox())) return false;
        if (entity == g.caster || entity == g.target.core() || isGardenWarden(entity)) return false;
        var asCaster = GARDENS.get(entity.getUUID());
        var asTarget = CONTESTANTS.get(entity.getUUID());
        if (asCaster != null && asCaster.caster == entity || asTarget != null && asTarget.target.core() == entity) return false;
        if (entity instanceof Projectile projectile) {
            Entity owner = projectile.getOwner();
            if (owner == g.caster || owner == g.target.core() || owner == g.warden) return false;
        }
        return !EntityFreezeManager.isFrozen(entity) && !CombatStatus.hasActionSession(entity) && !BodyslamManager.controlsMotion(entity)
                && !(entity instanceof LivingEntity living && (GrabOwnership.holds(living) || StunManager.hasControlLease(living)))
                && !(entity instanceof ServerPlayer player && TimeStopManager.isOwnerActive(player));
    }

    private static boolean avoidsOtherGardens(Garden current, AABB box) {
        for (var other : GARDENS.values()) {
            if (other != current && other.active && other.level == current.level
                    && GardenBoundary.intersects(other.center, RADIUS, box)) return false;
        }
        return true;
    }

    public static boolean permitsBoundaryPush(EntityTeleportEvent event) {
        return event instanceof GardenBoundary.Push;
    }
    public static GardenShell gardenShell(Entity entity) {
        if (!(entity instanceof LivingEntity) || entity.isRemoved() || entity.isSpectator()) return null;
        if (entity.level().isClientSide) return clientGardenShell.apply(entity);
        Garden garden = CONTESTANTS.get(entity.getUUID());
        return garden != null && garden.active && garden.target.core() == entity && garden.alive()
                && ParryManager.clock(garden.caster) < garden.end ? garden.shell : null;
    }

    public static double gardenTravelFraction(Entity entity, Vec3 from, Vec3 delta) {
        GardenShell shell = gardenShell(entity);
        return shell == null ? 1 : shell.travelFraction(entity.getBoundingBox().move(from.subtract(entity.position())), delta);
    }
    public static boolean isGardenWarden(Entity warden) {
        return warden instanceof Warden && warden.getPersistentData().hasUUID(WARDEN_MARKER);
    }
    public static long gardenCooldown(ServerPlayer player) {
        return LongCooldownLedger.remaining(player, Kind.GARDEN);
    }

    public static long voidCooldown(ServerPlayer player) {
        return LongCooldownLedger.remaining(player, Kind.VOID);
    }

    static void clearCooldowns(ServerPlayer player) {
        LongCooldownLedger.clear(player, Kind.VOID);
        LongCooldownLedger.clear(player, Kind.GARDEN);
    }
    public static boolean canWardenTarget(Warden warden, Entity target) {
        var garden = WARDENS.get(warden.getUUID());
        return garden != null && garden.warden == warden && garden.active && garden.alive() && target == garden.target.core()
                && target.position().distanceToSqr(garden.center) <= RADIUS * RADIUS
                && CombatTargets.legal(garden.caster, garden.target.struck(), garden.target.core());
    }
    private static void viewers(Garden garden, boolean justActivated) {
        var next = new HashSet<ServerPlayer>();
        double range = RADIUS + 80;
        DomainVisualPayload scene = garden.active ? garden.visual(Phase.GARDEN_ACTIVE, garden.start, garden.end)
                : garden.visual(Phase.GARDEN_BUILD, garden.buildStart, Math.min(garden.deadline, garden.buildStart + garden.chunks.size() + 1));
        for (var player : garden.level.players()) {
            if (player == garden.caster || player.distanceToSqr(garden.center) <= range * range) {
                next.add(player);
                if (garden.observers.add(player) || justActivated) {
                    if (garden.active) DerivedSkillSync.send(player, garden.payload(true));
                    DomainVisualPayload.send(player, scene);
                }
            }
        }
        garden.observers.removeIf(player -> {
            if (next.contains(player)) return false;
            if (garden.active) DerivedSkillSync.send(player, garden.payload(false));
            DomainVisualPayload.send(player, garden.visual(Phase.FORGET, 0, 0));
            return true;
        });
    }
    private static void close(Garden g) {
        if (!GARDENS.remove(g.caster.getUUID(), g)) return;
        CONTESTANTS.remove(g.target.core().getUUID(), g);
        g.poison = null;
        long now = ParryManager.clock(g.caster);
        try {
            if (g.active) LongCooldownLedger.start(g.caster, Kind.GARDEN);
            try {
                try { g.reservation.close(); }
                finally {
                    try { releaseAggro(g, now); }
                    finally {
                        if (g.warden != null) {
                            WARDENS.remove(g.warden.getUUID(), g);
                            g.warden.discard();
                        }
                    }
                }
            }
            finally {
                CombatFacing.end(g.caster, g.facing);
            }
            var scene = g.visual(g.active ? Phase.GARDEN_END : Phase.GARDEN_ABORT, now, now + (g.active ? 38 : 12));
            if (g.active) g.syncContestant(false);
            for (var viewer : g.observers) {
                if (g.active) DerivedSkillSync.send(viewer, g.payload(false));
                DomainVisualPayload.send(viewer, scene);
            }
        } finally {
            g.observers.clear();
            AbilityTransactions.finish(g.execution);
        }
    }
    private static void clear(Entity entity) {
        var cast = VOIDS.get(entity.getUUID());
        if (cast != null && cast.caster == entity) cancelVoid(cast, ParryManager.clock(cast.caster));
        var asWarden = WARDENS.get(entity.getUUID());
        if (asWarden != null && asWarden.warden == entity) releaseAggro(asWarden, ParryManager.clock(asWarden.caster));
        for (var g : new ArrayList<>(GARDENS.values())) if (g.caster == entity || g.target.core() == entity) close(g);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void tick(ServerTickEvent.Post e) {
        long now = e.getServer().overworld().getGameTime();
        for (var cast : new ArrayList<>(VOIDS.values())) {
            try { step(cast, now); }
            catch (RuntimeException error) {
                AbilityTransactions.fail(cast.execution, error);
                cancelVoid(cast, now);
                if (cast.execution == null) com.mojang.logging.LogUtils.getLogger().error("Void domain {} failed", cast.id, error);
            } catch (Error error) {
                AbilityTransactions.fail(cast.execution, error);
                cancelVoid(cast, now);
                throw error;
            }
        }
        for (var mark : new ArrayList<>(VOID_MARKS)) {
            if (!VOID_MARKS.contains(mark)) continue;
            try {
                if (mark.update(now, now % 20 == 0) && VOID_MARKS.remove(mark)) mark.lease.close();
            }
            catch (RuntimeException error) {
                AbilityTransactions.fail(mark.cast.execution, error);
                if (VOID_MARKS.remove(mark)) mark.lease.close();
            }
        }
        for (var g : new ArrayList<>(GARDENS.values())) {
            try { step(g, now); }
            catch (RuntimeException error) {
                AbilityTransactions.fail(g.execution, error);
                close(g);
                if (g.execution == null) com.mojang.logging.LogUtils.getLogger().error("Garden domain {} failed", g.id, error);
            } catch (Error error) {
                AbilityTransactions.fail(g.execution, error);
                close(g);
                throw error;
            }
        }
    }
    @SubscribeEvent public static void wardenDamage(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event) {
        var source=event.getSource();
        if (!(source.getDirectEntity() instanceof Warden warden) || !canWardenTarget(warden,event.getEntity())) return;
        boolean sonic=source.is(net.minecraft.world.damagesource.DamageTypes.SONIC_BOOM);
        if(sonic || source.is(net.minecraft.world.damagesource.DamageTypes.MOB_ATTACK))
            event.setAmount(WARDENS.get(warden.getUUID()).stats.warden(event.getAmount(),sonic));
    }
    @SubscribeEvent public static void damage(EntityInvulnerabilityCheckEvent e) {
        if (!e.getEntity().level().isClientSide && e.getSource().getEntity() instanceof Warden warden
                && isGardenWarden(warden) && !canWardenTarget(warden, e.getEntity())) e.setInvulnerable(true);
    }
    @SubscribeEvent public static void join(EntityJoinLevelEvent e) {
        if (!e.getLevel().isClientSide && isGardenWarden(e.getEntity())) {
            var owner = WARDENS.get(e.getEntity().getUUID());
            if (owner != null && owner.warden == e.getEntity()) return;
            e.setCanceled(true);
            e.getEntity().discard();
        }
    }
    @SubscribeEvent public static void drops(LivingDropsEvent e) { if (isGardenWarden(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void experience(LivingExperienceDropEvent e) { if (isGardenWarden(e.getEntity())) e.setDroppedExperience(0); }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e) { if (!e.getLevel().isClientSide) clear(e.getEntity()); }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void death(LivingDeathEvent e) { if (!e.isCanceled()) clear(e.getEntity()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { clear(e.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { clear(e.getEntity()); }
    @SubscribeEvent public static void stopping(ServerStoppingEvent event) {
        long now = event.getServer().overworld().getGameTime();
        for (var cast : List.copyOf(VOIDS.values())) if (cast.caster.server == event.getServer()) cancelVoid(cast, now);
        for (var garden : List.copyOf(GARDENS.values())) if (garden.caster.server == event.getServer()) close(garden);
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        CONTESTANTS.clear(); VOIDS.clear(); VOID_MARKS.clear(); GARDENS.clear(); WARDENS.clear();
    }
    private DomainSkills() {}
}
