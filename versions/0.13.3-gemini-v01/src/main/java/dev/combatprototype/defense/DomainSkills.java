package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.DerivedSkillStatePayload;
import dev.combatprototype.network.DerivedSkillSync;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityInvulnerabilityCheckEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingExperienceDropEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class DomainSkills {
    private static final int VOID_RADIUS = 10, VOID_WINDUP = 4, VOID_STUN = 100, VOID_CD = 1200;
    private static final int RADIUS = 15, GARDEN_TICKS = 300, GARDEN_CD = 12000, POISON_TICKS = 200;
    private static final int POISON_AMPLIFIER = 254;
    private static final String WARDEN_MARKER = "combatprototype:garden_warden";
    private static final Map<UUID, VoidCast> VOIDS = new HashMap<>();
    private static final Map<UUID, Garden> GARDENS = new HashMap<>();
    private static final Map<UUID, Garden> WARDENS = new HashMap<>();
    private static final Map<UUID, Long> VOID_READY = new HashMap<>(), GARDEN_READY = new HashMap<>();
    public static Predicate<Entity> clientHidden = ignored -> false;

    private record VoidCast(ServerPlayer caster, ServerLevel level, UUID phase, long due) {}
    private static final class Garden {
        final UUID id = UUID.randomUUID();
        final ServerPlayer caster;
        final ServerLevel level;
        final UUID stop;
        final long deadline;
        final Vec3 center;
        final CombatTargets.Target target;
        final GrabOwnership reservation;
        final List<ChunkPos> chunks;
        final Set<ServerPlayer> observers = new HashSet<>();
        int checked;
        boolean active;
        long start, end;
        Warden warden;
        MobEffectInstance poison;
        Garden(ServerPlayer caster, TimeStopManager.Snapshot stop, CombatTargets.Target target, GrabOwnership reservation) {
            this.caster = caster;
            level = caster.serverLevel();
            this.stop = stop.source();
            deadline = ParryManager.clock(caster) + stop.remainingTicks();
            center = caster.position();
            this.target = target;
            this.reservation = reservation;
            chunks = chunks(center, RADIUS);
        }
        DerivedSkillStatePayload payload(boolean show) {
            return new DerivedSkillStatePayload(DerivedSkillStatePayload.GARDEN, show, id, caster.getUUID(),
                    level.dimension().location(), center, RADIUS, start, end);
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
        VOIDS.put(caster.getUUID(), new VoidCast(caster, caster.serverLevel(), source, now + VOID_WINDUP));
        ParryManager.derivedStarted(caster, source);
        ChargeManager.cancel(caster);
        return true;
    }
    private static void step(VoidCast cast, long now) {
        var p = cast.caster;
        if (!canCast(p) || p.level() != cast.level || !phase(p, cast.phase)) {
            VOIDS.remove(p.getUUID(), cast);
            return;
        }
        if (now < cast.due) return;
        VOID_READY.put(p.getUUID(), now + VOID_CD);
        try {
            for (var target : DerivedTargets.sphere(p, p.position(), VOID_RADIUS)) {
                if (VOIDS.get(p.getUUID()) != cast || !canCast(p) || !phase(p, cast.phase)) break;
                if (DerivedPermission.allowed(p, target)) StunManager.holdForKeepingImpulse(target.core(), VOID_STUN);
            }
        } finally {
            VOIDS.remove(p.getUUID(), cast);
        }
    }

    static boolean beginGarden(ServerPlayer caster, UUID source) {
        long now = ParryManager.clock(caster);
        if (!canCast(caster) || CombatStatus.hasActionSession(caster) || GARDENS.containsKey(caster.getUUID())
                || GARDEN_READY.getOrDefault(caster.getUUID(), 0L) > now) return false;
        var stop = TimeStopManager.snapshot(caster);
        if (stop == null || !stop.source().equals(source)) return false;
        var target = DerivedTargets.aimedBody(caster, 10);
        if (target == null || !DerivedPermission.allowed(caster, target) || !source.equals(TimeStopManager.sourceId(caster))) return false;
        var reservation = GrabOwnership.acquire(target.core());
        if (reservation == null) return false;
        var garden = new Garden(caster, stop, target, reservation);
        if (!withinBorder(garden)) { reservation.close(); return false; }
        GARDENS.put(caster.getUUID(), garden);
        ParryManager.derivedStarted(caster, source);
        ChargeManager.cancel(caster);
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
            maintainLock(g);
            viewers(g);
            return;
        }
        if (!preparing(g, now)) { close(g); return; }
        if (g.checked < g.chunks.size()) {
            if (!available(g, g.chunks.get(g.checked++))) close(g);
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
        WARDENS.put(warden.getUUID(), g);
        if (!g.level.addFreshEntity(warden) || GARDENS.get(g.caster.getUUID()) != g || !preparing(g, now)
                || g.chunks.stream().anyMatch(pos -> !available(g, pos))
                || !TimeStopManager.endForGrab(g.caster, g.stop)) { close(g); return; }
        if (GARDENS.get(g.caster.getUUID()) != g || !g.alive() || warden.isRemoved()) { close(g); return; }
        g.start = now;
        g.end = now + GARDEN_TICKS;
        g.active = true;
        GARDEN_READY.put(g.caster.getUUID(), now + GARDEN_CD);
        g.reservation.close();
        var poison = new MobEffectInstance(MobEffects.POISON, POISON_TICKS, POISON_AMPLIFIER, false, false, false);
        if (net.neoforged.neoforge.common.CommonHooks.canMobEffectBeApplied(g.caster, poison, g.caster)) g.poison = poison;
        warden.setNoAi(false);
        warden.getBrain().setMemoryWithExpiry(MemoryModuleType.DIG_COOLDOWN, Unit.INSTANCE, GARDEN_TICKS + 1);
        warden.increaseAngerAt(g.target.core(), 150, false);
        viewers(g);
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
    public static boolean isGardenWarden(Entity warden) {
        return warden instanceof Warden && warden.getPersistentData().hasUUID(WARDEN_MARKER);
    }
    public static long gardenCooldown(ServerPlayer player) {
        return Math.max(0, GARDEN_READY.getOrDefault(player.getUUID(), 0L) - ParryManager.clock(player));
    }
    public static boolean canWardenTarget(Warden warden, Entity target) {
        var garden = WARDENS.get(warden.getUUID());
        return garden != null && garden.warden == warden && garden.active && garden.alive() && target == garden.target.core()
                && target.position().distanceToSqr(garden.center) <= RADIUS * RADIUS
                && CombatTargets.legal(garden.caster, garden.target.struck(), garden.target.core());
    }
    private static void viewers(Garden garden) {
        var next = new HashSet<ServerPlayer>();
        double range = RADIUS + 80;
        for (var player : garden.level.players()) {
            if (player == garden.caster || player.distanceToSqr(garden.center) <= range * range) {
                next.add(player);
                if (garden.observers.add(player)) DerivedSkillSync.send(player, garden.payload(true));
            }
        }
        if (next.add(garden.caster) && garden.observers.add(garden.caster)) DerivedSkillSync.send(garden.caster, garden.payload(true));
        garden.observers.removeIf(player -> {
            if (next.contains(player)) return false;
            DerivedSkillSync.send(player, garden.payload(false));
            return true;
        });
    }
    private static void close(Garden g) {
        if (!GARDENS.remove(g.caster.getUUID(), g)) return;
        g.reservation.close();
        g.poison = null;
        if (g.warden != null) {
            WARDENS.remove(g.warden.getUUID(), g);
            g.warden.discard();
        }
        for (var viewer : g.observers) DerivedSkillSync.send(viewer, g.payload(false));
        g.observers.clear();
    }
    private static void clear(Entity entity) {
        var cast = VOIDS.get(entity.getUUID());
        if (cast != null && cast.caster == entity) VOIDS.remove(entity.getUUID(), cast);
        for (var g : new ArrayList<>(GARDENS.values())) if (g.caster == entity || g.target.core() == entity) close(g);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void tick(ServerTickEvent.Post e) {
        long now = e.getServer().overworld().getGameTime();
        for (var cast : new ArrayList<>(VOIDS.values())) step(cast, now);
        for (var g : new ArrayList<>(GARDENS.values())) {
            try { step(g, now); } catch (RuntimeException | Error error) { close(g); throw error; }
        }
        VOID_READY.values().removeIf(end -> end <= now);
        GARDEN_READY.values().removeIf(end -> end <= now);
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
        VOIDS.clear(); VOID_READY.clear(); GARDEN_READY.clear();
    }
    private DomainSkills() {}
}
