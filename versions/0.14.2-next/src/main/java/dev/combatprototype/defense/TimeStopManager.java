package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Fixed, three-dimensional loaded-entity regions. World and block ticks are never stopped here. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class TimeStopManager {
    private static final Map<UUID, TimeStop> OWNERS = new LinkedHashMap<>();
    // Join can fire before a chunk is FULL. Defer all freeze engine/world interaction until a server tick.
    private static final Deque<Entity> PENDING_JOIN = new ArrayDeque<>();
    private record Confrontation(UUID original, UUID counter) {
        boolean includes(UUID id) { return original.equals(id) || counter.equals(id); }
    }

    private static final class TimeStop implements ParryEffects.RunningEffect {
        final ServerPlayer owner;
        final ResourceKey<Level> dimension;
        final Vec3 center;
        final UUID source = UUID.randomUUID();
        final double radius;
        final TimeStopLifetime lifetime;
        final Map<UUID, Entity> captured = new LinkedHashMap<>();
        final Map<UUID, CounterStopWindow> counters = new LinkedHashMap<>();
        final Set<UUID> waivedPenalties = new HashSet<>();
        final Confrontation confrontation;
        TimeStopOwnerFlight flight;
        Entity preparingGrab;
        boolean active = true;
        boolean handedOff;

        TimeStop(ServerPlayer owner) {
            this(owner, null);
        }

        TimeStop(ServerPlayer owner, Confrontation confrontation) {
            this.owner = owner;
            this.confrontation = confrontation;
            dimension = owner.level().dimension();
            center = owner.position();
            radius = Math.clamp(CombatConfig.TIME_STOP_RADIUS.get(), 10.0, 64.0);
            lifetime = new TimeStopLifetime(ParryManager.clock(owner), CombatConfig.TIME_STOP_TICKS.get(),
                    CombatConfig.TIME_STOP_ATTACK_END_TICKS.get());
        }

        @Override public UUID sourceId() { return source; }

        boolean contains(Entity entity) {
            // The AABB is only a candidate query. Do not turn the accepted sphere into a cube.
            return entity.level() == owner.level() && center.distanceToSqr(entity.position()) <= radius * radius + 1.0E-9;
        }

        boolean maintain() {
            if (!active) return false;
            long now = ParryManager.clock(owner);
            if (!owner.isAlive() || owner.isRemoved() || owner.isSpectator()
                    || !owner.level().dimension().equals(dimension) || center.distanceToSqr(owner.position()) > radius * radius) {
                stop();
                return false;
            }
            if (!lifetime.activeAt(now)) { stop(true); return false; }
            return true;
        }

        void capture(Entity struck) {
            if (!active || struck == owner || struck.isRemoved() || !struck.isAlive()) return;
            Entity entity = core(struck);
            if (entity == null || entity == owner || entity == preparingGrab
                    || entity.level() != owner.level() || entity.isRemoved() || !entity.isAlive()) return;
            if (captured.get(entity.getUUID()) == entity && EntityFreezeManager.hasSource(entity, source)) return;
            Entity previous = captured.put(entity.getUUID(), entity);
            if (previous != null && previous != entity) EntityFreezeManager.removeSource(previous, source);
            // Reserve ownership before the freeze engine moves/enforces the entity; setPos can re-enter observe.
            EntityFreezeManager.addSource(entity, source);
            if (entity instanceof ServerPlayer defender) {
                if (confrontation == null && EntityFreezeManager.hasSource(defender, source))
                    counters.computeIfAbsent(defender.getUUID(), id -> new CounterStopWindow(
                            opponents(owner, defender) && ParryManager.canReceiveCounter(defender)));
                ParryManager.freezeChanged(defender);
            }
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
            if (entity instanceof ServerPlayer player) {
                var counter = counters.get(player.getUUID());
                if (counter != null) counter.invalidateWindow();
                ParryManager.freezeChanged(player);
            }
        }

        @Override public boolean isActive() { return maintain(); }
        @Override public int remainingTicks() {
            if (!maintain()) return 0;
            return lifetime.remainingTicks(ParryManager.clock(owner));
        }
        @Override public void stop() { stop(false); }
        private void stop(boolean deadline) {
            if (!active) return;
            active = false;
            lifetime.stop();
            if (flight != null) { flight.close(); flight = null; }
            if (OWNERS.get(owner.getUUID()) == this) OWNERS.remove(owner.getUUID());
            TimeStopOrdinaryAttack.stopEnded(owner, source);
            TimeStopSwordTap.cancel(owner);
            dev.combatprototype.attack.TimeStopGrabManager.cancelPending(owner);
            try {
                DimensionCutManager.timeStopEnded(owner, source);
                BodyslamManager.timeStopEnded(owner, source, deadline);
            } finally {
                var thawing = new ArrayList<>(captured.values());
                captured.clear();
                for (Entity entity : thawing) {
                    EntityFreezeManager.removeSource(entity, source);
                    if (entity instanceof ServerPlayer player) ParryManager.freezeChanged(player);
                }
                if (handedOff || confrontation != null) ParryManager.retireHandedOffEffect(owner, this);
                else ParryManager.effectEnded(owner, this);
                for (var entry : counters.entrySet()) if (entry.getValue().owesPenalty())
                    applyPenalty(entry.getKey());
                counters.clear();
                if (confrontation != null) {
                    applyPenalty(confrontation.original());
                    applyPenalty(confrontation.counter());
                }
                ParryManager.freezeChanged(owner);
            }
        }

        private void applyPenalty(UUID player) {
            if (!waivedPenalties.contains(player)) ParryManager.confrontationEnded(owner.server, player);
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
        stop.flight = TimeStopOwnerFlight.grant(player);
        ParryManager.freezeChanged(player);
        stop.scanLoadedEntities();
        return stop;
    }

    private static boolean opponents(ServerPlayer caster, ServerPlayer defender) {
        return !(caster instanceof FakePlayer) && !(defender instanceof FakePlayer)
                && CombatTargets.legal(caster, defender, defender) && CombatTargets.legal(defender, caster, caster);
    }

    /** Only this source's actual freeze (or its duel participants) holds the parry clocks. */
    static boolean pausesParry(ServerPlayer player) { return pausesParry(player.getUUID(), player); }

    static boolean pausesParry(UUID id, ServerPlayer player) {
        for (TimeStop stop : OWNERS.values()) {
            if (!stop.active) continue;
            if (stop.owner == player || stop.confrontation != null && stop.confrontation.includes(id)) return true;
            var counter = stop.counters.get(id);
            if (counter != null && counter.owesPenalty()) return true;
            if (player != null && stop.captured.get(id) == player && EntityFreezeManager.hasSource(player, stop.source))
                return true;
        }
        return false;
    }

    static boolean duelHoldsOrdinaryParry(ServerPlayer player) {
        for (TimeStop stop : OWNERS.values()) {
            if (stop.active && stop.confrontation != null && stop.confrontation.includes(player.getUUID())) return true;
            var counter = stop.counters.get(player.getUUID());
            if (stop.active && counter != null && counter.owesPenalty()) return true;
        }
        return false;
    }

    /** Reset an already incurred duel penalty without granting or reopening another defense window. */
    static void waivePendingCooldown(UUID player) {
        for (var stop : OWNERS.values()) {
            var attempt = stop.counters.get(player);
            boolean participant = stop.confrontation != null && stop.confrontation.includes(player);
            if (stop.active && (participant || attempt != null && attempt.owesPenalty())) stop.waivedPenalties.add(player);
        }
    }

    static boolean openCounter(ServerPlayer defender, long now) {
        if (!ParryManager.canUseCounterInput(defender) || duelHoldsOrdinaryParry(defender)) return false;
        TimeStop offered = null;
        for (TimeStop stop : new ArrayList<>(OWNERS.values())) {
            var counter = stop.counters.get(defender.getUUID());
            if (counter == null || !stop.maintain() || !EntityFreezeManager.hasSource(defender, stop.source)) continue;
            var stage = counter.stage(now);
            if (stage == CounterStopWindow.Stage.WINDOW) return false;
            if (offered == null && stage == CounterStopWindow.Stage.OFFERED && opponents(stop.owner, defender)) offered = stop;
        }
        return offered != null && ParryManager.canReceiveCounter(defender)
                && offered.counters.get(defender.getUUID()).press(now, CombatConfig.COUNTER_STOP_WINDOW_TICKS.get());
    }

    static CounterFeedback counterFeedback(ServerPlayer defender, long now) {
        byte stage = 0;
        for (TimeStop stop : OWNERS.values()) {
            var counter = stop.counters.get(defender.getUUID());
            if (counter == null || !stop.active || !EntityFreezeManager.hasSource(defender, stop.source)) continue;
            switch (counter.stage(now)) {
                case WINDOW -> { return new CounterFeedback((byte) 2, counter.remaining(now)); }
                case OFFERED -> stage = 1;
                case FAILED -> { if (stage == 0) stage = 3; }
                default -> {}
            }
        }
        return new CounterFeedback(stage, 0);
    }

    record CounterFeedback(byte stage, int windowTicks) {}

    /** Called only for a real, eligible hit, after the resident damage checks have accepted it. */
    static boolean tryCounterHit(ServerPlayer defender, DamageSource damage, long now) {
        if (!(damage.getEntity() instanceof ServerPlayer caster)) return false;
        TimeStop old = OWNERS.get(caster.getUUID());
        if (old == null || old.owner != caster || !old.maintain() || !EntityFreezeManager.hasSource(defender, old.source)
                || !ParryManager.canUseCounterInput(defender) || !opponents(caster, defender)) return false;
        var counter = old.counters.get(defender.getUUID());
        if (counter == null || counter.stage(now) != CounterStopWindow.Stage.WINDOW || OWNERS.containsKey(defender.getUUID()))
            return false;
        TimeStop replacement = new TimeStop(defender, new Confrontation(caster.getUUID(), defender.getUUID()));
        if (!ParryManager.beginCounterEffect(defender, replacement, now)) return false;
        counter.win();
        old.handedOff = true;
        OWNERS.put(defender.getUUID(), replacement);
        CounterStopCooldowns.get(defender.server).startIndependent(defender.getUUID(), CombatConfig.COUNTER_STOP_COOLDOWN_TICKS.get());
        // Acquire replacement leases first. An entity common to both spheres is never thawed in between.
        replacement.scanLoadedEntities();
        replacement.capture(caster); // The original caster is the one required counter victim.
        old.stop();
        // The replacement owner must already be thawed; revoke the old flight before granting the new one.
        replacement.flight = TimeStopOwnerFlight.grant(defender);
        ParryManager.freezeChanged(caster);
        ParryManager.freezeChanged(defender);
        return true;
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

    static boolean endForGrab(ServerPlayer player, UUID expectedSource, Entity target, BooleanSupplier prepare) {
        TimeStop stop = OWNERS.get(player.getUUID());
        if (stop == null || stop.owner != player || !stop.source.equals(expectedSource) || !stop.maintain()
                || stop.lifetime.hasPerformance() || stop.preparingGrab != null) return false;
        stop.preparingGrab = target;
        try {
            stop.forget(target);
            return prepare.getAsBoolean() && endForGrab(player, expectedSource);
        } finally {
            stop.preparingGrab = null;
            if (stop.maintain() && stop.contains(target)) stop.capture(target);
        }
    }

    /** Reserve only the caster's current source, before either original deadline can expire. */
    public static boolean beginDimensionCut(ServerPlayer player, UUID expectedSource, UUID instanceId, int durationTicks) {
        TimeStop stop = OWNERS.get(player.getUUID());
        if (stop == null || stop.owner != player || !stop.source.equals(expectedSource) || !stop.maintain()
                || !stop.lifetime.beginPerformance(ParryManager.clock(player), instanceId, durationTicks)) return false;
        ParryManager.derivedStarted(player, expectedSource);
        return true;
    }

    static boolean beginBodyslamLeadIn(ServerPlayer player, UUID expectedSource, UUID instanceId, int ticks) {
        TimeStop stop = OWNERS.get(player.getUUID());
        return stop != null && stop.owner == player && stop.source.equals(expectedSource) && stop.maintain()
                && stop.lifetime.beginApproach(ParryManager.clock(player), instanceId, ticks);
    }

    /** Grip has passed real collision and parry checks. Only this one body moves while this source still freezes the scene. */
    static boolean detachSuperGrip(ServerPlayer p, UUID source, UUID cast, Entity victim) {
        var stop=OWNERS.get(p.getUUID());
        if(stop==null || stop.owner!=p || !stop.source.equals(source) || !stop.maintain() || !stop.lifetime.awaitSuperBranch(ParryManager.clock(p),cast)) return false;
        stop.preparingGrab=victim; stop.forget(victim); ParryManager.derivedStarted(p,source); return true;
    }
    static boolean commitSuperBranch(ServerPlayer p, UUID source, UUID cast, Entity victim) {
        var stop=OWNERS.get(p.getUUID());
        if(stop==null || stop.owner!=p || !stop.source.equals(source) || stop.preparingGrab!=victim || !stop.maintain()
                || !stop.lifetime.commitSuperBranch(ParryManager.clock(p),cast)) return false;
        return true;
    }
    /** Only the held source can contribute the parry cooldown. The throw itself runs in normal time. */
    static boolean endBodyslamLeadIn(ServerPlayer player, UUID source, UUID cast, boolean caught, boolean missed) {
        TimeStop stop = OWNERS.get(player.getUUID());
        if (stop == null || stop.owner != player || !stop.source.equals(source) || !stop.lifetime.ownsPerformance(cast)) return false;
        if (!caught && !missed) { releaseReservation(stop,cast); return true; }
        if (!stop.maintain()) return false;
        if (caught) ParryManager.derivedStarted(player, source);
        if (missed) ParryManager.markBodyslamMiss(player, source);
        stop.stop();
        return true;
    }

    public static boolean dimensionCutActive(ServerPlayer player, UUID expectedSource, UUID instanceId) {
        TimeStop stop = OWNERS.get(player.getUUID());
        return stop != null && stop.owner == player && stop.source.equals(expectedSource) && stop.maintain()
                && stop.lifetime.ownsPerformance(instanceId);
    }

    /** Returning a lease exposes the original deadlines, without restarting either clock. */
    public static void endDimensionCut(ServerPlayer player, UUID expectedSource, UUID instanceId) {
        TimeStop stop = OWNERS.get(player.getUUID());
        if (stop != null && stop.owner == player && stop.source.equals(expectedSource)
                && stop.lifetime.ownsPerformance(instanceId)) releaseReservation(stop,instanceId);
    }

    private static void releaseReservation(TimeStop stop, UUID cast) {
        if (!stop.lifetime.release(cast)) return;
        Entity target=stop.preparingGrab; stop.preparingGrab=null;
        if(stop.maintain() && target!=null && stop.contains(target)) stop.capture(target);
    }

    /** Invoke after real health/absorption loss, and before a forced kill can remove its freeze state. */
    public static void effectiveAttack(ServerPlayer attacker, Entity struck) {
        TimeStop stop = OWNERS.get(attacker.getUUID());
        if (stop == null || stop.owner != attacker || !stop.maintain()) return;
        Entity entity = core(struck);
        if (entity == null || entity == attacker || stop.captured.get(entity.getUUID()) != entity && stop.preparingGrab != entity) return;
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

    static boolean watchesFlight(Entity entity) {
        if (entity.level().isClientSide) return false;
        for (TimeStop stop : OWNERS.values()) if (stop.active && stop.owner.level() == entity.level()) return true;
        return false;
    }

    record FlightCrossing(TimeStop stop, Vec3 point) {
        boolean freeze(Entity entity) {
            if (!stop.maintain()) return false;
            TimeStopFlight.placeAtBoundary(entity, point);
            stop.capture(entity);
            observe(entity);
            return EntityFreezeManager.isFrozen(entity);
        }
    }

    static FlightCrossing firstFlightCrossing(Entity entity, Vec3 end) {
        Vec3 from = entity.position();
        Vec3 movement = end.subtract(from);
        double first = Double.POSITIVE_INFINITY;
        TimeStop source = null;
        for (TimeStop stop : OWNERS.values()) {
            if (!stop.active || stop.owner.level() != entity.level()) continue;
            Vec3 offset = from.subtract(stop.center);
            double hit = FlightBoundary.entry(offset.x, offset.y, offset.z, movement.x, movement.y, movement.z, stop.radius);
            if (hit < first) { first = hit; source = stop; }
        }
        if (source == null) return null;
        Vec3 point = from.lerp(end, first);
        return entity.level().hasChunkAt(BlockPos.containing(point)) ? new FlightCrossing(source, point) : null;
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
    @SubscribeEvent public static void stopping(ServerStoppingEvent event) {
        for (TimeStop stop : new ArrayList<>(OWNERS.values())) stop.stop();
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        OWNERS.clear(); PENDING_JOIN.clear(); TimeStopOwnerFlight.clearAll();
    }

    private static void endOwned(Entity entity) {
        TimeStop stop = OWNERS.get(entity.getUUID());
        if (stop != null && stop.owner == entity) stop.stop();
        if (entity instanceof ServerPlayer p) TimeStopOwnerFlight.invalidate(p);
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
