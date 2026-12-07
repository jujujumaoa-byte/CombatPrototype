package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.aim.CombatFacing;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.DerivedSkillStatePayload;
import dev.combatprototype.network.CombatFacingPayload;
import dev.combatprototype.network.DerivedSkillSync;
import dev.combatprototype.network.DomainVisualPayload;
import dev.combatprototype.network.DomainVisualPayload.Phase;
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
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class DomainSkills {
    public static final int VOID_RADIUS = 10, VOID_WINDUP = 4, VOID_STUN = 100, VOID_CD = 1200;
    public static final int RADIUS = 15, GARDEN_TICKS = 300, GARDEN_CD = 4800, POISON_TICKS = 200;
    private static final int POISON_AMPLIFIER = 254;
    private static final String WARDEN_MARKER = "combatprototype:garden_warden";
    private static final Map<UUID, VoidCast> VOIDS = new HashMap<>();
    private static final List<VoidMark> VOID_MARKS = new ArrayList<>();
    private static final Map<UUID, Garden> GARDENS = new HashMap<>();
    private static final Map<UUID, Garden> CONTESTANTS = new HashMap<>();
    private static final Map<UUID, Garden> WARDENS = new HashMap<>();
    private static final Map<UUID, Long> VOID_READY = new HashMap<>(), GARDEN_READY = new HashMap<>();
    public static Predicate<Entity> clientHidden = ignored -> false;
    public static Function<Entity, GardenShell> clientGardenShell = ignored -> null;

    private record VoidCast(ServerPlayer caster, ServerLevel level, UUID phase, UUID id, Vec3 origin, long due,
                            Vec3 look, CombatFacingPayload facing) {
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
        Garden(ServerPlayer caster, TimeStopManager.Snapshot stop, CombatTargets.Target target, GrabOwnership reservation) {
            this.caster = caster;
            level = caster.serverLevel();
            stats=dev.combatprototype.attack.PveDamage.snapshot(caster);
            this.stop = stop.source();
            buildStart = ParryManager.clock(caster);
            deadline = buildStart + stop.remainingTicks();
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
        return cast != null && cast.caster == entity || garden != null && garden.caster == entity && !garden.active;
    }
    public static boolean hidden(Entity entity) {
        if (entity.level().isClientSide) return clientHidden.test(entity);
        var garden = GARDENS.get(entity.getUUID());
        return garden != null && garden.caster == entity && garden.active && garden.alive();
    }

    static boolean beginVoid(ServerPlayer caster, UUID source) {
        long now = ParryManager.clock(caster);
        if (!canCast(caster) || CombatStatus.hasActionSession(caster) || !phase(caster, source)
                || VOID_READY.getOrDefault(caster.getUUID(), 0L) > now) return false;
        var cast = new VoidCast(caster, caster.serverLevel(), source, UUID.randomUUID(), caster.position(), now + VOID_WINDUP,
                CombatAim.look(caster), CombatFacing.begin(caster, CombatAim.current(caster), VOID_WINDUP + 4));
        VOIDS.put(caster.getUUID(), cast);
        ChargeManager.cancel(caster);
        near(cast, cast.visual(Phase.VOID_WINDUP, cast.origin, now, cast.due, caster));
        return true;
    }
    private static void step(VoidCast cast, long now) {
        var p = cast.caster;
        if (!canCast(p) || p.level() != cast.level || !phase(p, cast.phase)) {
            cancelVoid(cast, now);
            return;
        }
        if (now < cast.due) return;
        ParryManager.derivedStarted(p,cast.phase,ParryCost.VOID);
        VOID_READY.put(p.getUUID(), now + VOID_CD);
        Vec3 center = p.position();
        near(cast, cast.visual(Phase.VOID_EXPAND, center, now, now + VOID_STUN, p));
        try {
            for (var target : DerivedTargets.sphere(p, center, VOID_RADIUS)) {
                if (VOIDS.get(p.getUUID()) != cast || !canCast(p) || !phase(p, cast.phase)) break;
                if (!DerivedPermission.allowed(p, target)) continue;
                var lease = StunManager.holdForKeepingImpulse(target.core(), VOID_STUN);
                if (lease != null) {
                    var mark = new VoidMark(cast, center, target.core(), lease, now, new HashSet<>());
                    mark.update(now, true);
                    VOID_MARKS.add(mark);
                }
            }
        } finally {
            VOIDS.remove(p.getUUID(), cast);
        }
    }

    private static void near(VoidCast cast, DomainVisualPayload state) {
        for (var viewer : cast.level.players()) {
            if (viewer == cast.caster || viewer.distanceToSqr(state.center()) <= 64 * 64)
                DomainVisualPayload.send(viewer, state);
        }
    }

    private static void cancelVoid(VoidCast cast, long now) {
        if (VOIDS.remove(cast.caster.getUUID(), cast)) {
            CombatFacing.end(cast.caster, cast.facing);
            near(cast, cast.visual(Phase.VOID_CANCEL, cast.origin, now, now, cast.caster));
        }
    }

    static boolean beginGarden(ServerPlayer caster, UUID source) {
        long now = ParryManager.clock(caster);
        if (!canCast(caster) || CombatStatus.hasActionSession(caster) || GARDENS.containsKey(caster.getUUID())
                || GARDEN_READY.getOrDefault(caster.getUUID(), 0L) > now) return false;
        var stop = TimeStopManager.snapshot(caster);
        if (stop == null || !stop.source().equals(source)) return false;
        var target = DerivedTargets.aimedBody(caster, 10);
        if (target == null || CONTESTANTS.containsKey(target.core().getUUID()) || isGardenWarden(target.core())
                || !DerivedPermission.allowed(caster, target) || !source.equals(TimeStopManager.sourceId(caster))) return false;
        var reservation = GrabOwnership.acquire(target.core());
        if (reservation == null) return false;
        var garden = new Garden(caster, stop, target, reservation);
        if (!withinBorder(garden)) { reservation.close(); return false; }
        GARDENS.put(caster.getUUID(), garden);
        CONTESTANTS.put(target.core().getUUID(), garden);
        garden.facing = CombatFacing.begin(caster, CombatAim.current(caster), garden.chunks.size() + 6);
        ChargeManager.cancel(caster);
        viewers(garden, false);
        return true;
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
    private static boolean preparing(Garden g, long now) {
        return g.alive() && canCast(g.caster) && now < g.deadline && g.stop.equals(TimeStopManager.sourceId(g.caster))
                && withinBorder(g) && g.target.core().position().distanceToSqr(g.center) <= RADIUS * RADIUS
                && g.caster.position().distanceToSqr(g.center) <= RADIUS * RADIUS
                && CombatTargets.legal(g.caster, g.target.struck(), g.target.core());
    }
    private static void step(Garden g, long now) {
        if (!g.alive() || !withinBorder(g)) { close(g); return; }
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
            else close(g);
            return;
        }
        if (g.chunks.stream().anyMatch(pos -> !available(g, pos))) { close(g); return; }
        activate(g, now);
    }

    private static void activate(Garden g, long now) {
        Warden warden = EntityType.WARDEN.create(g.level);
        if (warden == null || !safeSpawn(g, warden)) { close(g); return; }
        warden.setPersistenceRequired();
        warden.setNoAi(true);
        warden.getPersistentData().putUUID(WARDEN_MARKER, g.id);
        g.warden = warden;
        g.summonPoint = warden.position();
        WARDENS.put(warden.getUUID(), g);
        if (!g.level.addFreshEntity(warden) || GARDENS.get(g.caster.getUUID()) != g || !preparing(g, now)
                || g.chunks.stream().anyMatch(pos -> !available(g, pos))
                || !TimeStopManager.endForGrab(g.caster, g.stop,ParryCost.STOP_ULTIMATE)) { close(g); return; }
        if (GARDENS.get(g.caster.getUUID()) != g || !g.alive() || warden.isRemoved()) { close(g); return; }
        g.start = now;
        g.end = now + GARDEN_TICKS;
        g.active = true;
        containContestant(g);
        g.syncContestant(true);
        GARDEN_READY.put(g.caster.getUUID(), now + GARDEN_CD);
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
        return Math.max(0, GARDEN_READY.getOrDefault(player.getUUID(), 0L) - ParryManager.clock(player));
    }

    static void clearCooldowns(ServerPlayer player) {
        VOID_READY.remove(player.getUUID());
        GARDEN_READY.remove(player.getUUID());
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
        if (g.active) g.syncContestant(false);
        CombatFacing.end(g.caster, g.facing);
        g.reservation.close();
        g.poison = null;
        long now = ParryManager.clock(g.caster);
        var scene = g.visual(g.active ? Phase.GARDEN_END : Phase.GARDEN_ABORT, now, now + (g.active ? 38 : 12));
        try {
            releaseAggro(g, now);
        } finally {
            if (g.warden != null) {
                WARDENS.remove(g.warden.getUUID(), g);
                g.warden.discard();
            }
            for (var viewer : g.observers) {
                if (g.active) DerivedSkillSync.send(viewer, g.payload(false));
                DomainVisualPayload.send(viewer, scene);
            }
            g.observers.clear();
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
        for (var cast : new ArrayList<>(VOIDS.values())) step(cast, now);
        VOID_MARKS.removeIf(mark -> mark.update(now, now % 20 == 0));
        for (var g : new ArrayList<>(GARDENS.values())) {
            try { step(g, now); } catch (RuntimeException | Error error) { close(g); throw error; }
        }
        VOID_READY.values().removeIf(end -> end <= now);
        GARDEN_READY.values().removeIf(end -> end <= now);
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
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) {
        for (var g : new ArrayList<>(GARDENS.values())) close(g);
        CONTESTANTS.clear(); VOIDS.clear(); VOID_MARKS.clear(); VOID_READY.clear(); GARDEN_READY.clear();
    }
    private DomainSkills() {}
}
