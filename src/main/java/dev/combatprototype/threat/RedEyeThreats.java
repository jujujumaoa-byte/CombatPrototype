package dev.combatprototype.threat;

import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.defense.BStepManager;
import dev.combatprototype.defense.BasicParryResolvedEvent;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.TimeStopManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static dev.combatprototype.threat.ThreatEvent.*;
import static dev.combatprototype.threat.VanillaThreats.*;

/** Routes red-eye control through the server threat ledger without submitting a damage attempt. */
public final class RedEyeThreats {
    public enum Counterbreak { PARRY, AVOIDANCE }

    private enum WarningState { OPEN, DECIDED, EXPIRED }

    public static final class Warning {
        private final ServerLevel level;
        private final LivingEntity core;
        private final UUID confrontation;
        private final Key key;
        private final long commitmentTick;
        private final long decisionTick;
        private final Geometry committedGeometry;
        private WarningState state = WarningState.OPEN;
        @Nullable
        private Object avoidanceAuthority;

        private Warning(ServerLevel level, LivingEntity core, UUID confrontation, Key key, long commitmentTick,
                        long decisionTick, Geometry committedGeometry) {
            this.level = level;
            this.core = core;
            this.confrontation = confrontation;
            this.key = key;
            this.commitmentTick = commitmentTick;
            this.decisionTick = decisionTick;
            this.committedGeometry = committedGeometry;
        }
    }

    public static final class Contact {
        private final Warning warning;
        private final ServerPlayer player;

        private Contact(Warning warning, ServerPlayer player) {
            this.warning = warning;
            this.player = player;
        }

        public ServerPlayer player() { return player; }
        public LivingEntity core() { return warning.core; }
        public UUID confrontation() { return warning.confrontation; }
        public Key key() { return warning.key; }
        public long decisionTick() { return warning.decisionTick; }
    }

    private record Decision(Observation observation, @Nullable Counterbreak counterbreak) {}

    @Nullable
    public static Warning warn(ServerLevel level, LivingEntity core, UUID confrontation, @Nullable Warning interrupted,
                               long now, long decisionTick, Geometry geometry) {
        if (interrupted != null && (interrupted.state != WarningState.EXPIRED || interrupted.level != level
                || interrupted.core != core || !interrupted.confrontation.equals(confrontation))) {
            throw new IllegalArgumentException("Red-eye retry does not match an interrupted warning");
        }
        var source = new Source(BasicParryResolvedEvent.RED_EYE_ADAPTER, core.getUUID(), core.getUUID(), level.dimension());
        Key prior = interrupted == null ? null : interrupted.key;
        Key key = ledger(level).scheduleRedEye(source, prior, now, decisionTick, geometry);
        return key == null ? null : new Warning(level, core, confrontation, key, now, decisionTick, geometry);
    }

    public static void expire(Warning warning, long now) {
        if (warning.state == WarningState.OPEN) warning.state = WarningState.EXPIRED;
        var ledger = ledger(warning.level);
        var event = ledger.event(warning.key).orElse(null);
        if (event != null && (event.stage() == Stage.CANDIDATE || event.stage() == Stage.COMMITTED)) {
            ledger.expire(warning.key, now);
        }
    }

    public static boolean avoidanceCurrent(Warning warning) {
        return ledger(warning.level).ownsAuthority(BasicParryResolvedEvent.RED_EYE_ADAPTER, warning.avoidanceAuthority);
    }

    public static boolean eligible(ServerPlayer player, LivingEntity core) {
        return player.level() == core.level() && vulnerableTarget(player) && !player.isCreative()
                && CombatTargets.permitsCombatCredit(player, core) && !friendly(core, player);
    }

    public static void resolve(Warning warning, Geometry geometry, long now, BooleanSupplier current,
                               Predicate<ServerPlayer> control, BiConsumer<ServerPlayer, Counterbreak> counterbreak) {
        if (warning.state != WarningState.OPEN || now != warning.decisionTick) return;
        warning.state = WarningState.DECIDED;
        var decided = new HashSet<UUID>();
        var observations = new ArrayList<Observation>();
        var avoiders = new ArrayList<ServerPlayer>();
        for (var player : List.copyOf(warning.level.players())) {
            if (!current.getAsBoolean()) break;
            if (!eligible(player, warning.core) || !decided.add(player.getUUID())) continue;
            var decision = decide(warning, player, geometry, now, control);
            if (decision == null) continue;
            observations.add(decision.observation());
            if (decision.counterbreak() == Counterbreak.AVOIDANCE) avoiders.add(player);
            if (decision.counterbreak() == Counterbreak.PARRY && current.getAsBoolean() && eligible(player, warning.core)) {
                counterbreak.accept(player, Counterbreak.PARRY);
            }
        }
        if (!current.getAsBoolean()) {
            expire(warning, now);
            return;
        }
        var ledger = ledger(warning.level);
        var adapter = BasicParryResolvedEvent.RED_EYE_ADAPTER;
        if (!ledger.isAdapterEnabled(adapter)) return;
        Object authority = ledger.authority(adapter);
        if (!ledger.resolve(warning.key, now, geometry, observations.toArray(Observation[]::new))
                || !ledger.ownsAuthority(adapter, authority) || !current.getAsBoolean()) return;
        var phase = ledger.event(warning.key).orElse(null);
        if (phase == null || phase.stage() != Stage.RESOLVED) return;
        warning.avoidanceAuthority = authority;
        for (var player : avoiders) {
            if (eligible(player, warning.core)) counterbreak.accept(player, Counterbreak.AVOIDANCE);
        }
    }

    @Nullable
    private static Decision decide(Warning warning, ServerPlayer player, Geometry geometry, long now,
                                   Predicate<ServerPlayer> control) {
        var core = warning.core;
        var box = player.getBoundingBox();
        boolean inRange = geometry.intersects(box);
        Movement movement = inRange ? null : exit(player, geometry, warning.commitmentTick + 1);
        if (!inRange && (movement == null || !warning.committedGeometry.intersects(movement.before()))) return null;
        Vec3 eye = player.getEyePosition();
        Vec3 exposedEye = movement == null ? eye : eye.add(movement.before().getCenter().subtract(box.getCenter()));

        Counterbreak grant = null;
        Observation observation;
        if (!clear(warning.level, core, exposedEye)) {
            observation = outcome(player, Obstruction.BLOCK, Outcome.BLOCKED, Evidence.AUTHORITATIVE);
        } else if (CombatStatus.isOrdinaryPhased(player) || EvasiveEffects.isPhased(player)
                || EvasiveEffects.isDodging(player) || TimeStopManager.isOwnerActive(player)) {
            observation = outcome(player, Obstruction.CLEAR, Outcome.HIGHER_IMMUNITY, Evidence.AUTHORITATIVE);
        } else if (movement != null) {
            observation = avoided(player, movement);
            grant = Counterbreak.AVOIDANCE;
        } else if (ParryManager.interceptRedEyeControl(new Contact(warning, player))) {
            observation = outcome(player, Obstruction.CLEAR, Outcome.PROTECTED, Evidence.AUTHORITATIVE);
            grant = Counterbreak.PARRY;
        } else if (ParryManager.basicStartupProtects(player, core.damageSources().mobAttack(core))) {
            observation = outcome(player, Obstruction.CLEAR, Outcome.HIGHER_IMMUNITY, Evidence.AUTHORITATIVE);
        } else {
            long bStep = BStepManager.protectionStarted(player);
            if (bStep != UNKNOWN_TICK) {
                observation = new Observation(player.getUUID(), Relationship.HOSTILE, Obstruction.CLEAR,
                        Outcome.B_STEP_IMMUNE, Evidence.PRE_IMMUNITY_COLLISION, new Movement(now, box, box), bStep);
                grant = Counterbreak.AVOIDANCE;
            } else {
                observation = outcome(player, Obstruction.CLEAR,
                        control.test(player) ? Outcome.HIT : Outcome.PROTECTED, Evidence.AUTHORITATIVE);
            }
        }
        return new Decision(observation, grant);
    }

    private static boolean clear(ServerLevel level, LivingEntity core, Vec3 eye) {
        return level.clip(new ClipContext(core.getEyePosition(), eye, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, core)).getType() == HitResult.Type.MISS;
    }

    private RedEyeThreats() {}
}
