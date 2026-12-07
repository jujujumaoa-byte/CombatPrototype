package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.ability.Ability;
import dev.combatprototype.ability.AbilityRequest;
import dev.combatprototype.ability.AbilityTransaction;
import dev.combatprototype.ability.AbilityTransactions;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.input.ServerInputArbiter;
import dev.combatprototype.playerrage.EmergencyHealth;
import dev.combatprototype.playerrage.PlayerRageKnockback;
import dev.combatprototype.rating.ServerRating;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import dev.combatprototype.ultimate.BodyslamTimeline;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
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
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Fixed, three-dimensional loaded-entity regions. World and block ticks are never stopped here. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class TimeStopManager {
    private static final int RATED_STARTUP_TICKS = 6;
    private static final int RATED_MAX_DURATION_TICKS = 180;
    private static final int EMERGENCY_TICKS = 180;
    private static final int EMERGENCY_GUARD_TICKS = 10;
    private static final Map<UUID, TimeStop> OWNERS = new LinkedHashMap<>();
    private static final Map<UUID, DetachedUltimate> DETACHED_ULTIMATES = new LinkedHashMap<>();
    private static final Map<UUID, TimeStop> EMERGENCIES = new LinkedHashMap<>();
    private static final Set<ServerPlayer> EMERGENCY_STARTING = new HashSet<>();
    private static final Map<UUID, EmergencyEnding> EMERGENCY_ENDINGS = new LinkedHashMap<>();
    private record EmergencyEnding(ServerPlayer player, ResourceKey<Level> dimension, long until) {
        boolean active() {
            return player.isAlive() && !player.isRemoved() && !player.hasDisconnected() && !player.isSpectator()
                    && dimension.equals(player.level().dimension()) && ParryManager.clock(player) < until;
        }
    }
    // Join can fire before a chunk is FULL. Defer all freeze engine/world interaction until a server tick.
    private static final Deque<Entity> PENDING_JOIN = new ArrayDeque<>();
    private record Confrontation(UUID original, UUID counter) {
        boolean includes(UUID id) { return original.equals(id) || counter.equals(id); }
    }

    private static final class DetachedUltimate {
        final ServerPlayer player;
        final ServerLevel level;
        final AbilityTransaction.Execution execution;
        boolean closing;

        DetachedUltimate(ServerPlayer player, AbilityTransaction.Execution execution) {
            this.player = player;
            this.level = player.serverLevel();
            this.execution = execution;
        }

        boolean actorPresent() {
            return player.serverLevel() == level && player.isAlive() && !player.isRemoved()
                    && !player.isSpectator() && !player.hasDisconnected();
        }
    }

    private static final class TimeStop implements ParryEffects.RunningEffect {
        final ServerPlayer owner;
        final ResourceKey<Level> dimension;
        final Vec3 center;
        final UUID source = UUID.randomUUID();
        final double radius;
        final long started;
        final boolean rated;
        final long emergencyGeneration;
        final TimeStopLifetime lifetime;
        final Map<UUID, Entity> captured = new LinkedHashMap<>();
        final Map<UUID, CounterStopWindow> counters = new LinkedHashMap<>();
        final Set<UUID> waivedPenalties = new HashSet<>();
        final Confrontation confrontation;
        TimeStopOwnerFlight flight;
        AbilityTransaction.Execution execution;
        Entity preparingGrab;
        boolean active = true;
        boolean handedOff;
        boolean releasing;
        boolean discardTreatment;
        AbilityTransaction.Execution waitingFor;

        TimeStop(ServerPlayer owner, boolean rated, Confrontation confrontation) {
            this(owner, rated, confrontation, 0);
        }

        TimeStop(ServerPlayer owner, boolean rated, Confrontation confrontation, long emergencyGeneration) {
            this.owner = owner;
            this.rated = rated;
            this.confrontation = confrontation;
            this.emergencyGeneration = emergencyGeneration;
            dimension = owner.level().dimension();
            center = owner.position();
            radius = Math.clamp(CombatConfig.TIME_STOP_RADIUS.get(), 10.0, 64.0);
            started = ParryManager.clock(owner);
            int duration = CombatConfig.TIME_STOP_TICKS.get();
            lifetime = new TimeStopLifetime(started, emergency() ? EMERGENCY_TICKS
                    : rated ? Math.min(duration, RATED_MAX_DURATION_TICKS) : duration,
                    CombatConfig.TIME_STOP_ATTACK_END_TICKS.get());
        }

        boolean emergency() { return emergencyGeneration != 0; }

        @Override public UUID sourceId() { return source; }
        @Override public AbilityTransaction.Execution execution() { return execution; }

        boolean contains(Entity entity) {
            // The AABB is only a candidate query. Do not turn the accepted sphere into a cube.
            return entity.level() == owner.level() && center.distanceToSqr(entity.position()) <= radius * radius + 1.0E-9;
        }

        boolean maintain() {
            if (!active) return false;
            long now = ParryManager.clock(owner);
            if (!ownerPresent()) {
                abort();
                return false;
            }
            if (!ownerWithinRange()) {
                stop(false, true, true);
                return false;
            }
            if (!holdsLifetime(now)) { stop(true, false, true); return false; }
            return true;
        }

        private boolean ownerPresent() {
            return owner.isAlive() && !owner.isRemoved() && !owner.isSpectator() && owner.level().dimension().equals(dimension)
                    && (!emergency() || !owner.hasDisconnected());
        }

        private boolean ownerWithinRange() {
            return center.distanceToSqr(owner.position()) <= radius * radius;
        }

        private boolean holdsLifetime(long now) {
            return lifetime.activeAt(now) || !rated && dev.combatprototype.finisher.FinisherManager.holdsStop(owner, source);
        }

        private boolean runningAt(long now) {
            return active && ownerPresent() && ownerWithinRange() && holdsLifetime(now);
        }

        private AbilityTransaction.Execution rangeExitUltimate() {
            if (execution == null || !ownerPresent() || owner.hasDisconnected()) return null;
            var child = execution.transaction().derived();
            if (child == null) return null;
            return switch (child.ability()) {
                case DIMENSION_CUT -> DimensionCutManager.ownsRangeExitPerformance(owner, source, child) ? child : null;
                case BODYSLAM -> BodyslamManager.ownsRangeExitPerformance(owner, source, child) ? child : null;
                default -> null;
            };
        }

        private boolean exemptsPlayer(ServerPlayer player) {
            if (emergencySession(player) != null) return true;
            if (confrontation != null && confrontation.original().equals(player.getUUID())) return false;
            TimeStop other = OWNERS.get(player.getUUID());
            return other != null && other.owner == player && other.runningAt(ParryManager.clock(player))
                    || CombatConfig.TIME_STOP_EXEMPT_TEAMMATES.get() && (owner.isAlliedTo(player) || player.isAlliedTo(owner));
        }

        void capture(Entity struck) {
            capture(struck, false);
        }

        void captureInRange(Entity struck) {
            capture(struck, true);
        }

        private void capture(Entity struck, boolean rangeCapture) {
            if (!active || struck == owner || struck.isRemoved() || !struck.isAlive()) return;
            Entity entity = core(struck);
            if (entity == null || entity == owner || entity == preparingGrab
                    || entity.level() != owner.level() || entity.isRemoved() || !entity.isAlive()) return;
            if (entity instanceof ServerPlayer player && exemptsPlayer(player)) {
                forget(entity);
                return;
            }
            if (rangeCapture && confrontation == null && entity instanceof ServerPlayer player && defersOrdinaryCapture(player)) return;
            if (captured.get(entity.getUUID()) == entity && EntityFreezeManager.hasSource(entity, source)) return;
            Entity previous = captured.put(entity.getUUID(), entity);
            if (previous != null && previous != entity) EntityFreezeManager.removeSource(previous, source);
            // Reserve ownership before the freeze engine moves/enforces the entity; setPos can re-enter observe.
            try {
                try { EntityFreezeManager.addSource(entity, source); }
                finally {
                    if (EntityFreezeManager.hasSource(entity, source)) AbilityTransactions.benefit(execution);
                }
                if (entity instanceof ServerPlayer defender) {
                    if (!emergency() && confrontation == null && EntityFreezeManager.hasSource(defender, source))
                        counters.computeIfAbsent(defender.getUUID(), id -> new CounterStopWindow(
                                opponents(owner, defender) && ParryManager.canReceiveCounter(defender)));
                    ParryManager.freezeChanged(defender);
                }
            } catch (RuntimeException failure) {
                if (execution == null) throw failure;
                AbilityTransactions.fail(execution, failure);
                abort();
            }
        }

        void scanLoadedEntities() {
            if (!maintain()) return;
            AABB box = new AABB(center.x - radius, center.y - radius, center.z - radius,
                    center.x + radius, center.y + radius, center.z + radius).inflate(1.0E-7);
            for (Entity entity : owner.level().getEntities(owner, box, target -> !target.isRemoved() && target.isAlive())) {
                if (contains(entity)) captureInRange(entity);
            }
            for (Entity entity : new ArrayList<>(captured.values())) {
                if (entity.isRemoved() || !entity.isAlive() || entity.level() != owner.level()
                        || entity instanceof ServerPlayer player && exemptsPlayer(player)) forget(entity);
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
        @Override public void stop() { stop(false, false, true); }
        private void abort() { stop(false, false, false); }
        private void stop(boolean deadline, boolean leftRange, boolean reconcile) {
            if (!active) return;
            releasing = true;
            active = false;
            lifetime.stop();
            OWNERS.remove(owner.getUUID(), this);
            try {
                try {
                    if (leftRange) {
                        var child = rangeExitUltimate();
                        if (child != null) {
                            if (emergency()) waitingFor = child;
                            DETACHED_ULTIMATES.put(owner.getUUID(), new DetachedUltimate(owner, child));
                        }
                    }
                } finally {
                    if (flight != null) { flight.close(); flight = null; }
                }
            } finally {
                var thawing = new ArrayList<>(captured.values());
                captured.clear();
                try {
                    for (Entity entity : thawing) {
                        try { EntityFreezeManager.removeSource(entity, source); }
                        catch (RuntimeException error) {
                            com.mojang.logging.LogUtils.getLogger().error("Time stop {} failed to release {}", source, entity.getUUID(), error);
                        }
                    }
                    TimeStopOrdinaryAttack.stopEnded(owner, source);
                    TimeStopSwordTap.cancel(owner);
                    dev.combatprototype.attack.TimeStopGrabManager.cancelPending(owner);
                    try { DimensionCutManager.timeStopEnded(owner, source, leftRange); }
                    finally { BodyslamManager.timeStopEnded(owner, source, deadline, leftRange); }
                    for (Entity entity : thawing)
                        if (entity instanceof ServerPlayer player) ParryManager.freezeChanged(player);
                    for (var entry : counters.entrySet()) if (entry.getValue().owesPenalty())
                        applyPenalty(entry.getKey());
                    if (confrontation != null) {
                        applyPenalty(confrontation.original());
                        applyPenalty(confrontation.counter());
                    }
                } finally {
                    counters.clear();
                    try {
                        if (handedOff || confrontation != null) ParryManager.retireHandedOffEffect(owner, this);
                        else ParryManager.effectEnded(owner, this);
                        ParryManager.freezeChanged(owner);
                    } finally {
                        try { AbilityTransactions.finish(execution); }
                        finally {
                            releasing = false;
                            if (emergency()) {
                                if (waitingFor == null || !AbilityTransactions.ownsExecution(owner, waitingFor, waitingFor.ability()))
                                    finishEmergency(this, owner.isAlive(), reconcile, AbilityTransactions.Termination.PLAYER_REPLACED);
                                else ParryManager.syncEmergency(owner);
                            } else if (reconcile && rated && !handedOff && ownerPresent()) reconcilePlayer(owner);
                        }
                    }
                }
            }
        }

        private void applyPenalty(UUID player) {
            if (!waivedPenalties.contains(player)) ParryManager.confrontationEnded(owner.server, player);
        }
    }

    public static ParryEffects.RunningEffect start(ServerPlayer player) {
        return start(player, false);
    }

    static ParryEffects.RunningEffect startRated(ServerPlayer player) {
        return start(player, true);
    }

    private static ParryEffects.RunningEffect start(ServerPlayer player, boolean rated) {
        if (player == null || player.level().isClientSide || !player.isAlive() || player.isRemoved() || player.isSpectator()
                || StunManager.isStunned(player) || EntityFreezeManager.isFrozen(player) || emergencySession(player) != null) return null;
        if (rated && (!player.server.isSameThread() || duelHoldsOrdinaryParry(player)
                || ParryManager.timeline(player).state() == ParryTimeline.State.ACTIVATING)) return null;
        TimeStop previous = OWNERS.get(player.getUUID());
        if (previous != null) {
            if (previous.owner == player && previous.maintain()) return null;
            previous.abort();
        }
        TimeStop stop = new TimeStop(player, rated, null);
        if (rated) {
            stop.execution = AbilityTransactions.commit(AbilityRequest.direct(player, Ability.TIME_STOP, true));
            if (stop.execution == null) return null;
        }
        try {
            if (rated) {
                if (!AttackWindup.beforeUse(player)) {
                    AbilityTransactions.fail(stop.execution);
                    return null;
                }
                ChargeManager.cancel(player);
                if (!AbilityTransactions.ownsExecution(player, stop.execution, Ability.TIME_STOP)) {
                    AbilityTransactions.fail(stop.execution);
                    return null;
                }
                AbilityTransactions.onAbort(stop.execution, stop::abort);
            }
            OWNERS.put(player.getUUID(), stop);
            stop.flight = TimeStopOwnerFlight.prepare(player);
            if (stop.flight != null) {
                boolean couldFly = player.mayFly();
                boolean wasFlying = player.getAbilities().flying;
                try { stop.flight.open(); }
                finally {
                    if (TimeStopOwnerFlight.owns(player) && !couldFly || !wasFlying && player.getAbilities().flying)
                        AbilityTransactions.benefit(stop.execution);
                }
            }
            ParryManager.freezeChanged(player);
            stop.scanLoadedEntities();
            if (rated && stop.active) AbilityTransactions.benefit(stop.execution);
            return stop;
        } catch (RuntimeException | Error error) {
            AbilityTransactions.fail(stop.execution, error);
            if (OWNERS.get(player.getUUID()) == stop) stop.abort();
            throw error;
        }
    }

    static void abortEffect(ParryEffects.RunningEffect effect) {
        if (effect instanceof TimeStop stop) stop.abort();
        else effect.stop();
    }

    public static boolean startEmergency(ServerPlayer player, long generation, boolean lethal) {
        if (player == null || !player.server.isSameThread() || player.isCreative() || player.hasDisconnected()
                || player instanceof FakePlayer || emergencySession(player) != null || !EmergencyHealth.cooldownReady(player)
                || !ServerRating.canEnterEmergency(player, generation, lethal) || !EMERGENCY_STARTING.add(player)) return false;
        TimeStop stop = null;
        boolean committed = false;
        try {
            AbilityTransactions.terminate(player, AbilityTransactions.Termination.EMERGENCY_HANDOFF);
            var previous = OWNERS.get(player.getUUID());
            if (previous != null && previous.owner == player) previous.abort();
            ParryManager.cancel(player);
            EvasiveEffects.cancel(player);
            FinisherManager.cancel(player, "emergency_handoff");
            ServerInputArbiter.emergencyBoundary(player);
            DerivedSkillInput.emergencyBoundary(player);
            TimeStopSwordTap.cancel(player);
            dev.combatprototype.attack.TimeStopGrabManager.cancelPending(player);
            ChargeManager.cancel(player);
            stop = new TimeStop(player, true, null, generation);
            if (!AbilityTransactions.emergencySlotReady(player) || !ServerRating.enterEmergency(player, generation, lethal)) return false;

            stop.execution = AbilityTransactions.openEmergency(player, generation);
            if (stop.execution == null) {
                ServerRating.exitEmergency(player, generation);
                return false;
            }
            EMERGENCIES.put(player.getUUID(), stop);
            EmergencyHealth.commit(player, generation, lethal);
            committed = true;
            OWNERS.put(player.getUUID(), stop);
            StunManager.cancel(player);
            PlayerRageKnockback.clear(player);
            player.setDeltaMovement(Vec3.ZERO);
            player.hurtMarked = true;
            for (TimeStop other : new ArrayList<>(OWNERS.values())) if (other != stop) other.forget(player);
            ParryManager.syncEmergency(player);
            stop.scanLoadedEntities();
            clearEmergencyDebuffs(stop);
            return true;
        } catch (RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().error("Emergency time stop {} failed", generation, failure);
            if (stop != null && emergencySession(player) == stop) stop.stop(false, false, committed);
            else ServerRating.exitEmergency(player, generation);
            return committed;
        } finally {
            EMERGENCY_STARTING.remove(player);
        }
    }

    private static void clearEmergencyDebuffs(TimeStop stop) {
        var player = stop.owner;
        if (emergencySession(player) != stop || !stop.runningAt(ParryManager.clock(player))) return;
        try {
            var configuredEffects = CombatConfig.EMERGENCY_CLEAR_DEBUFFS.get();
            var allowedEffects = CombatConfig.EMERGENCY_CLEAR_DEBUFFS.getDefault();
            if (CombatConfig.EMERGENCY_CLEAR_FIRE.get()) player.clearFire();
            for (var instance : new ArrayList<>(player.getActiveEffects())) {
                var effect = instance.getEffect();
                String id = effect.getRegisteredName();
                if (!allowedEffects.contains(id) || !configuredEffects.contains(id) || player.getEffect(effect) != instance) continue;
                player.removeEffect(effect);
                if (emergencySession(player) != stop || !stop.runningAt(ParryManager.clock(player))) return;
            }
        } catch (RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().error("Emergency time stop {} debuff cleanup failed", stop.emergencyGeneration, failure);
        }
    }

    private static TimeStop emergencySession(Entity entity) {
        if (!(entity instanceof ServerPlayer)) return null;
        var stop = EMERGENCIES.get(entity.getUUID());
        return stop != null && stop.owner == entity ? stop : null;
    }

    public static boolean hasEmergencySession(Entity entity) { return emergencySession(entity) != null; }

    static int emergencyRemaining(ServerPlayer player) {
        var stop = emergencySession(player);
        long now = ParryManager.clock(player);
        return stop != null && stop.runningAt(now) ? stop.lifetime.remainingTicks(now) : 0;
    }

    static boolean handleEmergencyPress(ServerPlayer player, long pressedAt) {
        var stop = emergencySession(player);
        if (stop == null) return false;
        if (stop.active && pressedAt >= stop.started + EMERGENCY_GUARD_TICKS
                && ParryManager.clock(player) >= stop.started + EMERGENCY_GUARD_TICKS
                && !CombatStatus.hasActionSession(player) && stop.execution.transaction().derived() == null
                && stop.maintain()) stop.stop();
        return true;
    }

    public static void emergencyExecutionEnded(ServerPlayer player, long generation, AbilityTransaction.Execution execution) {
        var stop = emergencySession(player);
        if (stop == null || stop.emergencyGeneration != generation || stop.execution.transaction() != execution.transaction()
                || execution != stop.execution.transaction().derived() || stop.releasing) return;
        if (stop.active) stop.stop();
        else if (stop.waitingFor == execution && !DETACHED_ULTIMATES.containsKey(player.getUUID()))
            finishEmergency(stop, player.isAlive(), true, AbilityTransactions.Termination.PLAYER_REPLACED);
    }

    private static void finishEmergency(TimeStop stop, boolean allowHeal, boolean endingProtection, AbilityTransactions.Termination reason) {
        var player = stop.owner;
        if (emergencySession(player) != stop || stop.releasing) return;
        stop.releasing = true;
        try {
            AbilityTransactions.terminate(player, reason);
        } finally {
            try {
                boolean transferring = player.getRemovalReason() == Entity.RemovalReason.CHANGED_DIMENSION;
                boolean allowTreatment = !stop.discardTreatment && (transferring || allowHeal && player.isAlive());
                EmergencyHealth.finish(player, stop.emergencyGeneration, allowTreatment);
            } finally {
                if (endingProtection && stop.ownerPresent()) EMERGENCY_ENDINGS.put(player.getUUID(),
                        new EmergencyEnding(player, stop.dimension, ParryManager.clock(player) + EMERGENCY_GUARD_TICKS));
                EMERGENCIES.remove(player.getUUID(), stop);
                ServerRating.exitEmergency(player, stop.emergencyGeneration);
                ParryManager.syncEmergency(player);
                if (endingProtection && stop.ownerPresent()) reconcilePlayer(player);
            }
        }
    }

    private static boolean defersOrdinaryCapture(ServerPlayer player) {
        var detached = DETACHED_ULTIMATES.get(player.getUUID());
        if (detached != null && detached.player == player && detached.actorPresent()
                && (detached.closing || AbilityTransactions.ownsExecution(player, detached.execution, detached.execution.ability()))) return true;
        var departing = OWNERS.get(player.getUUID());
        return departing != null && departing.owner == player && departing.active && !departing.ownerWithinRange()
                && departing.rangeExitUltimate() != null;
    }

    public static void withRangeExitCleanup(ServerPlayer player, AbilityTransaction.Execution execution, Runnable cleanup) {
        var detached = DETACHED_ULTIMATES.get(player.getUUID());
        if (detached == null || detached.player != player || detached.execution != execution || detached.closing) {
            cleanup.run();
            return;
        }
        detached.closing = true;
        try {
            cleanup.run();
        } finally {
            if (DETACHED_ULTIMATES.remove(player.getUUID(), detached)) {
                var stop = emergencySession(player);
                if (stop != null && stop.waitingFor == execution && !stop.releasing)
                    finishEmergency(stop, detached.actorPresent(), detached.actorPresent(), AbilityTransactions.Termination.PLAYER_REPLACED);
                else if (detached.actorPresent()) reconcilePlayer(player);
            }
        }
    }

    private static void reconcilePlayer(ServerPlayer player) {
        long now = ParryManager.clock(player);
        for (TimeStop stop : new ArrayList<>(OWNERS.values())) {
            if (stop.owner == player || stop.owner.level() != player.level() || !stop.runningAt(now)) continue;
            try {
                if (stop.exemptsPlayer(player)) stop.forget(player);
                else if (stop.contains(player)) stop.captureInRange(player);
            } catch (RuntimeException error) {
                com.mojang.logging.LogUtils.getLogger().error("Time stop {} failed to reconcile {}", stop.source, player.getUUID(), error);
            }
        }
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
        TimeStop replacement = new TimeStop(defender, false, new Confrontation(caster.getUUID(), defender.getUUID()));
        if (!ParryManager.beginCounterEffect(defender, replacement, now)) return false;
        counter.win();
        old.handedOff = true;
        OWNERS.put(defender.getUUID(), replacement);
        CounterStopCooldowns.get(defender.server).startIndependent(defender.getUUID(), CombatConfig.COUNTER_STOP_COOLDOWN_TICKS.get());
        // Acquire replacement leases first. An entity common to both spheres is never thawed in between.
        replacement.scanLoadedEntities();
        replacement.capture(caster); // The original caster is the one required counter victim.
        old.abort();
        // The replacement owner must already be thawed; revoke the old flight before granting the new one.
        reconcilePlayer(defender);
        replacement.flight = TimeStopOwnerFlight.grant(defender);
        ParryManager.freezeChanged(caster);
        ParryManager.freezeChanged(defender);
        return true;
    }

    public static boolean isOwnerActive(Entity entity) {
        TimeStop stop = OWNERS.get(entity.getUUID());
        return stop != null && stop.owner == entity && stop.maintain();
    }
    static boolean protectsOwner(Entity entity) {
        TimeStop stop = OWNERS.get(entity.getUUID());
        if (stop == null || stop.owner != entity || stop.emergency() || !stop.maintain()) return false;
        return !stop.rated || ParryManager.clock(stop.owner) - stop.started < RATED_STARTUP_TICKS;
    }

    /** The emergency damage branch takes priority for this entity, including its ending guard. */
    public static boolean emergencyProtection(Entity entity) {
        if (emergencySession(entity) != null) return true;
        var ending = EMERGENCY_ENDINGS.get(entity.getUUID());
        return ending != null && ending.player() == entity && ending.active();
    }

    public static boolean protectsEmergency(Entity entity, DamageSource damage) {
        return !entity.level().isClientSide && damage != null && !damage.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                && emergencyProtection(entity);
    }
    public static boolean hasOwnedSession(Entity entity) {
        TimeStop stop = OWNERS.get(entity.getUUID());
        return stop != null && stop.owner == entity && stop.active;
    }
    public static UUID sourceId(ServerPlayer player) {
        TimeStop stop = OWNERS.get(player.getUUID());
        return stop != null && stop.owner == player && stop.maintain() ? stop.source : null;
    }
    public static AbilityTransaction.Execution execution(ServerPlayer player, UUID source) {
        TimeStop stop = OWNERS.get(player.getUUID());
        return stop != null && stop.owner == player && stop.source.equals(source) && stop.maintain()
                ? stop.execution : null;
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
    public static boolean endForGrab(ServerPlayer player, UUID expectedSource) { return endForGrab(player,expectedSource,ParryCost.TRIPLE); }
    static boolean endForGrab(ServerPlayer player,UUID expectedSource,int cost) {
        TimeStop stop = OWNERS.get(player.getUUID());
        if (stop == null || stop.owner != player || !stop.maintain() || !stop.source.equals(expectedSource)
                || stop.lifetime.hasPerformance()) return false;
        if (stop.emergency()) {
            var child = stop.execution.transaction().derived();
            if (child == null || !AbilityTransactions.ownsExecution(player, child, child.ability())) return false;
            stop.waitingFor = child;
        }
        ParryManager.derivedStarted(player, expectedSource,cost);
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
            return prepare.getAsBoolean() && endForGrab(player, expectedSource,ParryCost.STOP_GRIP);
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
        ParryManager.derivedStarted(player, expectedSource,ParryCost.STOP_ULTIMATE);
        return true;
    }

    static boolean beginBodyslamLeadIn(ServerPlayer player, UUID expectedSource, UUID instanceId, int ticks) {
        TimeStop stop = OWNERS.get(player.getUUID());
        return stop != null && stop.owner == player && stop.source.equals(expectedSource) && stop.maintain()
                && stop.lifetime.beginApproach(ParryManager.clock(player), instanceId, ticks);
    }

    static boolean beginConfirmedBodyslam(ServerPlayer player, UUID source, UUID cast, BodyslamTimeline timing) {
        var stop = OWNERS.get(player.getUUID());
        return stop != null && stop.owner == player && stop.source.equals(source) && stop.maintain()
                && stop.lifetime.beginConfirmedBodyslam(ParryManager.clock(player), cast, timing);
    }

    static boolean detachConfirmedBodyslamGrip(ServerPlayer player, UUID source, UUID cast, Entity victim) {
        var stop = OWNERS.get(player.getUUID());
        if (stop == null || stop.owner != player || !stop.source.equals(source) || !stop.maintain()
                || !stop.lifetime.ownsPerformance(cast) || stop.preparingGrab != null) return false;
        stop.preparingGrab = victim;
        stop.forget(victim);
        return true;
    }

    /** Grip has passed real collision and parry checks. Only this one body moves while this source still freezes the scene. */
    static boolean detachSuperGrip(ServerPlayer p, UUID source, UUID cast, Entity victim, BodyslamTimeline timing) {
        var stop=OWNERS.get(p.getUUID());
        if(stop==null || stop.owner!=p || !stop.source.equals(source) || !stop.maintain() || !stop.lifetime.awaitSuperBranch(ParryManager.clock(p),cast,timing)) return false;
        stop.preparingGrab=victim; stop.forget(victim); ParryManager.derivedStarted(p,source,ParryCost.STOP_ULTIMATE); return true;
    }
    static boolean commitSuperBranch(ServerPlayer p, UUID source, UUID cast, Entity victim, BodyslamTimeline timing) {
        var stop=OWNERS.get(p.getUUID());
        if(stop==null || stop.owner!=p || !stop.source.equals(source) || stop.preparingGrab!=victim || !stop.maintain()
                || !stop.lifetime.commitSuperBranch(ParryManager.clock(p),cast,timing)) return false;
        return true;
    }
    /** Only the held source can contribute the parry cooldown. The throw itself runs in normal time. */
    static boolean endBodyslamLeadIn(ServerPlayer player, UUID source, UUID cast, boolean caught, boolean missed) {
        TimeStop stop = OWNERS.get(player.getUUID());
        if (stop == null || stop.owner != player || !stop.source.equals(source) || !stop.lifetime.ownsPerformance(cast)) return false;
        if (!caught && !missed) { releaseReservation(stop,cast); return true; }
        if (!stop.maintain()) return false;
        if (caught) ParryManager.derivedStarted(player, source,ParryCost.STOP_ULTIMATE);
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
        boolean running = stop.emergency() ? stop.runningAt(ParryManager.clock(stop.owner)) : stop.maintain();
        if(running && target!=null && stop.contains(target)) stop.capture(target);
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
        if (!stop.emergency()) stop.lifetime.effectiveAttack(ParryManager.clock(stop.owner));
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
            if (stop.contains(entity)) stop.captureInRange(entity);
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
        for (TimeStop stop : new ArrayList<>(EMERGENCIES.values())) {
            if (!stop.active && !stop.releasing && (!stop.ownerPresent() || stop.waitingFor == null
                    || !AbilityTransactions.ownsExecution(stop.owner, stop.waitingFor, stop.waitingFor.ability()))) {
                finishEmergency(stop, stop.owner.isAlive(), stop.ownerPresent(), AbilityTransactions.Termination.PLAYER_REPLACED);
            }
        }
        EMERGENCY_ENDINGS.values().removeIf(ending -> !ending.active());
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST) public static void left(EntityLeaveLevelEvent event) {
        Entity entity = event.getEntity();
        endOwned(entity);
        for (TimeStop stop : new ArrayList<>(OWNERS.values())) stop.forget(entity);
        PENDING_JOIN.removeIf(pending -> pending == entity);
    }
    public static void deathCommitted(ServerPlayer player, DamageSource source) {
        var stop = emergencySession(player);
        if (stop != null) stop.discardTreatment = true;
        try { AbilityTransactions.terminate(player, AbilityTransactions.Termination.DEATH); }
        finally {
            try { endOwned(player); }
            finally {
                try { ParryManager.cancel(player); }
                finally { ServerRating.deathCommitted(player, source); }
            }
        }
    }

    @SubscribeEvent public static void teleport(EntityTeleportEvent event) {
        if (!hasEmergencySession(event.getEntity()) && !FinisherManager.isInternalMovement(event.getEntity())) endOwned(event.getEntity());
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST) public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { endOwned(event.getEntity()); }
    @SubscribeEvent(priority = EventPriority.HIGHEST) public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { endOwned(event.getEntity()); }
    @SubscribeEvent(priority = EventPriority.HIGHEST) public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) { endOwned(event.getEntity()); }
    @SubscribeEvent(priority = EventPriority.HIGHEST) public static void clone(PlayerEvent.Clone event) { endOwned(event.getOriginal()); }
    @SubscribeEvent(priority = EventPriority.HIGHEST) public static void stopping(ServerStoppingEvent event) {
        for (TimeStop stop : new ArrayList<>(EMERGENCIES.values())) endOwned(stop.owner);
        for (TimeStop stop : new ArrayList<>(OWNERS.values())) stop.abort();
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        DETACHED_ULTIMATES.values().removeIf(detached -> detached.player.server == event.getServer());
        EMERGENCIES.clear(); EMERGENCY_STARTING.clear(); EMERGENCY_ENDINGS.clear();
        OWNERS.clear(); PENDING_JOIN.clear(); TimeStopOwnerFlight.clearAll();
    }

    private static void endOwned(Entity entity) {
        if (!(entity instanceof ServerPlayer player) || entity.level().isClientSide) return;
        var ending = EMERGENCY_ENDINGS.get(player.getUUID());
        if (ending != null && ending.player() == player) EMERGENCY_ENDINGS.remove(player.getUUID(), ending);
        var emergency = emergencySession(player);
        var detached = DETACHED_ULTIMATES.get(player.getUUID());
        if (detached != null && detached.player == player) DETACHED_ULTIMATES.remove(player.getUUID(), detached);
        try {
            TimeStop stop = OWNERS.get(player.getUUID());
            if (stop != null && stop.owner == entity) stop.abort();
        } finally {
            if (emergency != null) finishEmergency(emergency, player.isAlive(), false, AbilityTransactions.Termination.PLAYER_REPLACED);
            TimeStopOwnerFlight.invalidate(player);
        }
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
    public static boolean isDanceSource(ServerPlayer player, UUID source) {
        var stop = OWNERS.get(player.getUUID());
        return stop != null && stop.owner == player && stop.source.equals(source) && stop.maintain();
    }

    public static void finishDance(ServerPlayer player, UUID source) {
        var stop = OWNERS.get(player.getUUID());
        if (stop != null && stop.owner == player && stop.source.equals(source)) stop.stop();
    }

    private TimeStopManager() {}
}
