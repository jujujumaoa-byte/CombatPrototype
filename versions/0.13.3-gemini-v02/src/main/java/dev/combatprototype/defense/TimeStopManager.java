package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Fixed, three-dimensional loaded-entity regions. World and block ticks are never stopped here. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class TimeStopManager {
    private static final Map<UUID, TimeStop> OWNERS = new HashMap<>();
    // Join can fire before a chunk is FULL. Defer all freeze engine/world interaction until a server tick.
    private static final Deque<Entity> PENDING_JOIN = new ArrayDeque<>();

    private static final class TimeStop implements ParryEffects.RunningEffect {
        final ServerPlayer owner;
        final ResourceKey<Level> dimension;
        final Vec3 center;
        final UUID source = UUID.randomUUID();
        final double radius;
        final TimeStopLifetime lifetime;
        final Map<UUID, Entity> captured = new LinkedHashMap<>();
        boolean active = true;

        TimeStop(ServerPlayer owner) {
            this.owner = owner;
            dimension = owner.level().dimension();
            center = owner.position();
            radius = Math.clamp(CombatConfig.TIME_STOP_RADIUS.get(), 10.0, 64.0);
            lifetime = new TimeStopLifetime(ParryManager.clock(owner), CombatConfig.TIME_STOP_TICKS.get(),
                    CombatConfig.TIME_STOP_ATTACK_END_TICKS.get());
        }

        @Override public UUID sourceId() { return source; }

        boolean contains(Entity entity) {
            // The AABB is only a candidate query. Do not turn the accepted sphere into a cube.
            return entity.level() == owner.level() && center.distanceToSqr(entity.position()) <= radius * radius;
        }

        boolean maintain() {
            if (!active) return false;
            long now = ParryManager.clock(owner);
            if (!owner.isAlive() || owner.isRemoved() || owner.isSpectator()
                    || !owner.level().dimension().equals(dimension) || center.distanceToSqr(owner.position()) > radius * radius
                    || !lifetime.activeAt(now)) {
                stop();
                return false;
            }
            return true;
        }

        void capture(Entity struck) {
            if (!active || struck == owner || struck.isRemoved() || !struck.isAlive()) return;
            Entity entity = core(struck);
            if (entity == null || entity == owner || entity.level() != owner.level() || entity.isRemoved() || !entity.isAlive()) return;
            if (captured.get(entity.getUUID()) == entity && EntityFreezeManager.hasSource(entity, source)) return;
            Entity previous = captured.put(entity.getUUID(), entity);
            if (previous != null && previous != entity) EntityFreezeManager.removeSource(previous, source);
            // Reserve ownership before the freeze engine moves/enforces the entity; setPos can re-enter observe.
            EntityFreezeManager.addSource(entity, source);
        }

        void scanLoadedEntities() {
            if (!maintain()) return;
            AABB box = new AABB(center.x - radius, center.y - radius, center.z - radius,
                    center.x + radius, center.y + radius, center.z + radius).inflate(1.0E-7);
            for (Entity entity : owner.level().getEntities(owner, box, target -> !target.isRemoved() && target.isAlive())) {
                if (contains(entity)) capture(entity);
            }
            for (Entity entity : new ArrayList<>(captured.values())) {
                if (entity.isRemoved() || !entity.isAlive() || entity.level() != owner.level()) forget(entity);
            }
        }

        void forget(Entity entity) {
            if (captured.get(entity.getUUID()) != entity) return;
            captured.remove(entity.getUUID());
            EntityFreezeManager.removeSource(entity, source);
        }

        @Override public boolean isActive() { return maintain(); }
        @Override public int remainingTicks() {
            if (!maintain()) return 0;
            return lifetime.remainingTicks(ParryManager.clock(owner));
        }
        @Override public void stop() {
            if (!active) return;
            active = false;
            lifetime.stop();
            if (OWNERS.get(owner.getUUID()) == this) OWNERS.remove(owner.getUUID());
            try {
                DimensionCutManager.timeStopEnded(owner, source);
            } finally {
                for (Entity entity : new ArrayList<>(captured.values())) EntityFreezeManager.removeSource(entity, source);
                captured.clear();
                ParryManager.effectEnded(owner, this);
            }
        }
    }

    public static ParryEffects.RunningEffect start(ServerPlayer player) {
        if (player == null || player.level().isClientSide || !player.isAlive() || player.isRemoved() || player.isSpectator()
                || StunManager.isStunned(player) || EntityFreezeManager.isFrozen(player)) return null;
        TimeStop previous = OWNERS.get(player.getUUID());
        if (previous != null) {
            if (previous.owner == player && previous.maintain()) return null;
            previous.stop();
        }
        TimeStop stop = new TimeStop(player);
        OWNERS.put(player.getUUID(), stop);
        stop.scanLoadedEntities();
        return stop;
    }

    public static boolean isOwnerActive(Entity entity) {
        TimeStop stop = OWNERS.get(entity.getUUID());
        return stop != null && stop.owner == entity && stop.maintain();
    }
    public static UUID sourceId(ServerPlayer player) {
        TimeStop stop = OWNERS.get(player.getUUID());
        return stop != null && stop.owner == player && stop.maintain() ? stop.source : null;
    }
    public record Snapshot(UUID source, Vec3 center, double radius, int remainingTicks) {}
    public static Snapshot snapshot(ServerPlayer player) {
        TimeStop stop = OWNERS.get(player.getUUID());
        if (stop == null || stop.owner != player || !stop.maintain()) return null;
        return new Snapshot(stop.source, stop.center, stop.radius, stop.remainingTicks());
    }
    public static Vec3 center(ServerPlayer player) {
        TimeStop stop = OWNERS.get(player.getUUID());
        return stop != null && stop.owner == player && stop.maintain() ? stop.center : null;
    }

    /** Atomic identity check for the grab transaction; never stops a replacement time-stop source. */
    public static boolean endForGrab(ServerPlayer player, UUID expectedSource) {
        TimeStop stop = OWNERS.get(player.getUUID());
        if (stop == null || stop.owner != player || !stop.maintain() || !stop.source.equals(expectedSource)
                || stop.lifetime.hasPerformance()) return false;
        ParryManager.derivedStarted(player, expectedSource);
        stop.stop();
        return !stop.active;
    }

    /** Reserve only the caster's current source, before either original deadline can expire. */
    public static boolean beginDimensionCut(ServerPlayer player, UUID expectedSource, UUID instanceId, int durationTicks) {
        TimeStop stop = OWNERS.get(player.getUUID());
        if (stop == null || stop.owner != player || !stop.source.equals(expectedSource) || !stop.maintain()
                || !stop.lifetime.beginPerformance(ParryManager.clock(player), instanceId, durationTicks)) return false;
        ParryManager.derivedStarted(player, expectedSource);
        return true;
    }

    public static boolean dimensionCutActive(ServerPlayer player, UUID expectedSource, UUID instanceId) {
        TimeStop stop = OWNERS.get(player.getUUID());
        return stop != null && stop.owner == player && stop.source.equals(expectedSource) && stop.maintain()
                && stop.lifetime.ownsPerformance(instanceId);
    }

    /** Completion and safe abort end only the reserved source, without an attack-countdown tail. */
    public static void endDimensionCut(ServerPlayer player, UUID expectedSource, UUID instanceId) {
        TimeStop stop = OWNERS.get(player.getUUID());
        if (stop != null && stop.owner == player && stop.source.equals(expectedSource)
                && stop.lifetime.ownsPerformance(instanceId)) stop.stop();
    }

    /** Invoke after real health/absorption loss, and before a forced kill can remove its freeze state. */
    public static void effectiveAttack(ServerPlayer attacker, Entity struck) {
        TimeStop stop = OWNERS.get(attacker.getUUID());
        if (stop == null || stop.owner != attacker || !stop.maintain()) return;
        Entity entity = core(struck);
        if (entity == null || entity == attacker || stop.captured.get(entity.getUUID()) != entity) return;
        scheduleAttackEnd(stop);
    }

    /** A validated summon may hit a legal target outside the frozen set while its owner/path remain
     * inside the original sphere. It uses the same one-shot deadline, never a new duration/clock. */
    public static void effectiveSummonAttack(ServerPlayer attacker, Entity struck, UUID expectedSource) {
        TimeStop stop = OWNERS.get(attacker.getUUID());
        if (stop == null || stop.owner != attacker || !stop.source.equals(expectedSource) || !stop.maintain()) return;
        Entity entity = core(struck);
        if (entity == null || entity == attacker || entity.level() != attacker.level()) return;
        scheduleAttackEnd(stop);
    }
    private static void scheduleAttackEnd(TimeStop stop) {
        // No alive check: a lethal valid hit starts the countdown too.
        stop.lifetime.effectiveAttack(ParryManager.clock(stop.owner));
    }

    /** Called before autonomous work, and after normal movement by the root's narrow movement hook. */
    public static void observe(Entity entity) {
        if (entity.level().isClientSide || OWNERS.isEmpty()) return;
        for (TimeStop stop : new ArrayList<>(OWNERS.values())) {
            if (!stop.maintain()) continue;
            if (entity == stop.owner) continue; // maintain already checks this owner's fixed boundary.
            if (stop.contains(entity)) stop.capture(entity);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void entityTick(EntityTickEvent.Pre event) { observe(event.getEntity()); }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void joined(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide && !event.isCanceled() && !OWNERS.isEmpty()) PENDING_JOIN.add(event.getEntity());
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tickBefore(ServerTickEvent.Pre event) {
        while (!PENDING_JOIN.isEmpty()) observe(PENDING_JOIN.removeFirst());
        for (TimeStop stop : new ArrayList<>(OWNERS.values())) stop.scanLoadedEntities();
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tickAfter(ServerTickEvent.Post event) {
        for (TimeStop stop : new ArrayList<>(OWNERS.values())) stop.maintain();
    }
    @SubscribeEvent public static void left(EntityLeaveLevelEvent event) {
        Entity entity = event.getEntity();
        endOwned(entity);
        for (TimeStop stop : new ArrayList<>(OWNERS.values())) stop.forget(entity);
        PENDING_JOIN.removeIf(pending -> pending == entity);
    }
    @SubscribeEvent public static void died(LivingDeathEvent event) { endOwned(event.getEntity()); }
    @SubscribeEvent public static void teleport(EntityTeleportEvent event) { if(!dev.combatprototype.finisher.FinisherManager.isInternalMovement(event.getEntity()))endOwned(event.getEntity()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { endOwned(event.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { endOwned(event.getEntity()); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) { endOwned(event.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone event) { endOwned(event.getOriginal()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        for (TimeStop stop : new ArrayList<>(OWNERS.values())) stop.stop();
        OWNERS.clear(); PENDING_JOIN.clear();
    }

    private static void endOwned(Entity entity) {
        TimeStop stop = OWNERS.get(entity.getUUID());
        if (stop != null && stop.owner == entity) stop.stop();
    }
    private static Entity core(Entity struck) {
        Set<Entity> visited = new HashSet<>();
        Entity entity = struck;
        while (entity instanceof PartEntity<?> part) {
            if (!visited.add(entity) || visited.size() > 32) return null;
            entity = part.getParent();
            if (entity == null) return null;
        }
        return entity;
    }
    private TimeStopManager() {}
}
