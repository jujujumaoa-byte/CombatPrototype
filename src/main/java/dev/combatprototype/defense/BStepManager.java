package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.CombatDiagnostics;
import dev.combatprototype.attack.KnockbackSource;
import dev.combatprototype.network.CombatPresentationSync;
import dev.combatprototype.network.CombatPresentationSync.ActionPhase;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.threat.ThreatEvent;
import dev.combatprototype.threat.ThreatEvents;
import dev.combatprototype.threat.VanillaThreats;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class BStepManager {
    private static final int PROTECTION_TICKS = 10;
    private static final int COOLDOWN_TICKS = 50;
    private static final int REFUNDED_COOLDOWN_TICKS = 25;
    private static final int REINFORCEMENT_TICKS = 60;
    private static final float REINFORCEMENT_DAMAGE = 3;
    private static final double REINFORCEMENT_IMPULSE = 0.24;
    private static final double MIN_MOVE_SQUARED = 1.0E-8;
    private record PlayerKey(MinecraftServer server, UUID id) {}
    private record Step(long token, ThreatEvent.Movement movement, ActionPhase pose) {
        long started() { return movement.tick(); }
        boolean protects(long tick) { return tick >= started() && tick - started() < PROTECTION_TICKS; }
    }

    private static final class State {
        final ServerPlayer player;
        final ResourceKey<Level> dimension;
        Step step;
        long readyAt;
        long reinforcement;
        long reinforcementUntil;
        boolean reserved;
        boolean refunded;

        State(ServerPlayer player, Step step) {
            this.player = player;
            this.dimension = player.level().dimension();
            this.step = step;
            this.readyAt = step.started() + COOLDOWN_TICKS;
        }

        boolean valid(ServerPlayer candidate) {
            return player == candidate && player.level().dimension().equals(dimension) && player.isAlive()
                    && !player.isRemoved() && !player.isSpectator() && !player.isCreative();
        }
    }

    private static final Map<PlayerKey, State> PLAYERS = new HashMap<>();
    private static long nextReinforcement;

    private static PlayerKey key(ServerPlayer player) { return new PlayerKey(player.server, player.getUUID()); }

    private static State current(ServerPlayer player) {
        State state = PLAYERS.get(key(player));
        return state != null && state.valid(player) ? state : null;
    }

    static boolean tryStart(ServerPlayer player, long token, float forward, float left) {
        float yaw = player.getYRot();
        var requested = DirectionalDodge.request(forward, left, yaw, 1.0);
        if (requested == null || cooldownRemaining(player) > 0) return false;
        var before = player.getBoundingBox();
        Vec3 from = player.position();
        Vec3 to = SafeDodge.sweepSolid(player, from, new Vec3(requested.x(), 0, requested.z()));
        if (from.distanceToSqr(to) < MIN_MOVE_SQUARED) return false;
        EvasiveEffects.moveInternally(player, to, true);
        if (player.position().distanceToSqr(to) >= MIN_MOVE_SQUARED) return false;

        long now = ParryManager.clock(player);
        var move = new ThreatEvent.Movement(now, before, player.getBoundingBox(), now);
        var pose = representativeStep(token, now, player.position().subtract(from),
                Math.hypot(requested.x(), requested.z()), yaw);
        State state = new State(player, new Step(token, move, pose));
        State previous = current(player);
        if (previous != null && previous.reinforcementUntil > now) {
            state.reinforcement = previous.reinforcement;
            state.reinforcementUntil = previous.reinforcementUntil;
        }
        PLAYERS.put(key(player), state);
        VanillaThreats.recordBStep(player, move);
        CombatDiagnostics.log("b step player={} input={} tick={} distance={} readyAt={}",
                player.getUUID(), token, now, from.distanceTo(to), state.readyAt);
        return true;
    }

    static void publishStep(ServerPlayer player, long token) {
        var state = current(player);
        if (state != null && state.step != null && state.step.token() == token && state.step.pose() != null
                && state.step.protects(ParryManager.clock(player)) && !TimeStopManager.emergencyProtection(player)) {
            CombatPresentationSync.startAction(player, state.step.pose());
        }
    }

    static ActionPhase representativeStep(long token, long now, Vec3 displacement, double requestedDistance, float yaw) {
        double distance = displacement.horizontalDistance();
        if (!Double.isFinite(distance) || distance * distance < MIN_MOVE_SQUARED || !Float.isFinite(yaw)
                || !Double.isFinite(requestedDistance) || requestedDistance <= 0) return null;
        double angle = Math.toRadians(yaw);
        double forward = -Math.sin(angle) * displacement.x + Math.cos(angle) * displacement.z;
        double left = Math.cos(angle) * displacement.x + Math.sin(angle) * displacement.z;
        int sector = (int) Math.round(Math.atan2(left, forward) / (Math.PI / 4));
        String direction = switch (sector) {
            case 1 -> "forward_left";
            case 2 -> "left";
            case 3 -> "back_left";
            case 4, -4 -> "back";
            case -3 -> "back_right";
            case -2 -> "right";
            case -1 -> "forward_right";
            default -> "forward";
        };
        boolean shortened = requestedDistance - distance > SafeDodge.CONTACT_GAP;
        return new ActionPhase(token, "ux03_b_step_" + direction, shortened ? "short_step" : "step", now,
                now + (shortened ? 2 : 3));
    }

    public static int cooldownRemaining(ServerPlayer player) {
        State state = PLAYERS.get(key(player));
        return state == null || state.player != player ? 0 : (int) Math.max(0, state.readyAt - ParryManager.clock(player));
    }

    public static int protectionRemaining(ServerPlayer player) {
        long started = protectionStarted(player);
        return started < 0 ? 0 : (int) (started + PROTECTION_TICKS - ParryManager.clock(player));
    }

    public static long protectionStarted(ServerPlayer player) {
        State state = current(player);
        return state != null && state.step != null && state.step.protects(ParryManager.clock(player))
                ? state.step.started() : ThreatEvent.UNKNOWN_TICK;
    }

    static boolean immuneTo(Entity entity, DamageSource source) {
        return entity instanceof ServerPlayer player && protectionStarted(player) >= 0
                && EvasiveEffects.dodgeProtects(source, true);
    }

    public static boolean qualifies(ServerPlayer player, ThreatEvent.Avoidance proof, ThreatEvent phase) {
        if (phase == null || !proof.player().equals(player.getUUID()) || !proof.key().equals(phase.key())
                || !phase.source().dimension().equals(player.level().dimension())
                || phase.stage() != ThreatEvent.Stage.RESOLVED || proof.decisionTick() != phase.decisionTick()) return false;
        var observation = phase.observations().get(proof.player());
        if (observation == null || observation.outcome() != proof.outcome()) return false;
        if (proof.outcome() == ThreatEvent.Outcome.GEOMETRIC_AVOIDANCE) return true;
        var state = current(player);
        return proof.outcome() == ThreatEvent.Outcome.B_STEP_IMMUNE && state != null && state.step != null
                && state.step.started() == proof.actionTick() && state.step.protects(proof.decisionTick())
                && observation.bStepStartedTick() == state.step.started();
    }

    public static boolean confirm(ServerPlayer player, ThreatEvent.Avoidance proof, ThreatEvent phase) {
        State state = current(player);
        if (state == null || state.step == null || state.refunded || !qualifies(player, proof, phase)) return false;
        Step step = state.step;
        var consumed = ThreatEvents.ledger(player.server).event(proof.key()).orElse(null);
        if (consumed == null || !consumed.consumedPlayers().contains(player.getUUID())
                || !consumed.observations().equals(phase.observations())) return false;
        if (proof.outcome() == ThreatEvent.Outcome.GEOMETRIC_AVOIDANCE) {
            var move = consumed.observations().get(proof.player()).movement();
            var geometry = consumed.actualGeometry();
            if (move == null || geometry == null || move.bStepStartedTick() != step.started()
                    || proof.actionTick() != step.started() || !move.before().equals(step.movement().before())
                    || !geometry.intersects(step.movement().before()) || geometry.intersects(step.movement().after())) return false;
        }
        state.refunded = true;
        state.readyAt = step.started() + REFUNDED_COOLDOWN_TICKS;
        state.reinforcement = ++nextReinforcement;
        state.reinforcementUntil = proof.decisionTick() + REINFORCEMENT_TICKS;
        CombatDiagnostics.log("b step resolved player={} input={} key={} readyAt={} reinforcement={} expires={}",
                player.getUUID(), step.token(), proof.key(), state.readyAt, state.reinforcement, state.reinforcementUntil);
        ParryManager.syncBStep(player);
        NeoForge.EVENT_BUS.post(new BStepResolvedEvent(player, step.token(), proof));
        return true;
    }

    public static long reinforcement(ServerPlayer player) {
        State state = current(player);
        return state != null && ParryManager.clock(player) < state.reinforcementUntil ? state.reinforcement : 0;
    }

    public static Reinforcement reserveReinforcement(ServerPlayer player, long attackId) {
        State state = current(player);
        long token = reinforcement(player);
        if (state == null || state.reserved || token == 0 || !ServerRating.canReinforce(player, attackId))
            return Reinforcement.EMPTY;
        state.reserved = true;
        return new Reinforcement(state, token);
    }

    public static final class Reinforcement implements AutoCloseable {
        private static final Reinforcement EMPTY = new Reinforcement(null, 0);
        private final State state;
        private final long token;
        private boolean closed;

        private Reinforcement(State state, long token) {
            this.state = state;
            this.token = token;
        }

        public float damage() { return state != null && !closed ? REINFORCEMENT_DAMAGE : 0; }

        public long settle(boolean effective) {
            if (!effective || state == null || closed || current(state.player) != state
                    || reinforcement(state.player) != token) return 0;
            clearReinforcement(state.player);
            return token;
        }

        @Override public void close() {
            if (state == null || closed) return;
            closed = true;
            state.reserved = false;
        }
    }

    public static void reinforceKnockback(ServerPlayer player, LivingEntity target, DamageSource source, long token) {
        if (token > 0) PerfectCounterattack.extraKnockback(player, target, REINFORCEMENT_IMPULSE,
                PerfectCounterattack.Kind.SLASH, KnockbackSource.NORMAL, source);
    }

    public static void clearReinforcement(ServerPlayer player) {
        State state = PLAYERS.get(key(player));
        if (state != null && state.player == player) {
            state.reinforcement = 0;
            state.reinforcementUntil = 0;
        }
    }

    private static void invalidate(ServerPlayer player) {
        VanillaThreats.forgetWalk(player);
        State state = PLAYERS.get(key(player));
        if (state != null && state.player == player) {
            var step = state.step;
            state.step = null;
            clearReinforcement(player);
            if (step != null) CombatPresentationSync.transitionAction(player, step.pose(), null, "invalidated");
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void teleport(EntityTeleportEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !EvasiveEffects.isInternalMovement(player)) invalidate(player);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) invalidate(player);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            invalidate(player);
            PLAYERS.computeIfPresent(key(player), (key, state) -> state.player == player ? null : state);
        }
    }

    @SubscribeEvent
    public static void leave(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) invalidate(player);
    }

    @SubscribeEvent
    public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) invalidate(player);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) invalidate(player);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        long now = ThreatEvents.now(event.getServer());
        PLAYERS.entrySet().removeIf(entry -> {
            if (entry.getKey().server() != event.getServer()) return false;
            State state = entry.getValue();
            return now >= state.readyAt && now >= state.reinforcementUntil;
        });
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent event) {
        PLAYERS.keySet().removeIf(key -> key.server() == event.getServer());
    }

    private BStepManager() {}
}
