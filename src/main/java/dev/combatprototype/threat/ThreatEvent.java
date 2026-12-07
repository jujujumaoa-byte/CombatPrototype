package dev.combatprototype.threat;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Immutable server observation of one attack phase. All timestamps use the same server game clock. */
public record ThreatEvent(
        Key key,
        Source source,
        @Nullable UUID target,
        Relationship targetRelationship,
        Stage stage,
        long observedTick,
        long commitmentTick,
        long decisionTick,
        long updatedTick,
        @Nullable Geometry committedGeometry,
        @Nullable Geometry actualGeometry,
        Map<UUID, Observation> observations,
        Set<UUID> consumedPlayers
) {
    public static final long UNKNOWN_TICK = -1;

    public ThreatEvent {
        observations = Map.copyOf(observations);
        consumedPlayers = Set.copyOf(consumedPlayers);
    }

    public record Key(long attackId, int phaseId) {}

    /** Adapter ID is stable for the life of the server. The direct entity may be a projectile. */
    public record Source(String adapter, @Nullable UUID attacker, UUID directEntity, ResourceKey<Level> dimension) {
        public Source {
            if (adapter.isBlank()) throw new IllegalArgumentException("empty threat adapter ID");
            Objects.requireNonNull(directEntity);
            Objects.requireNonNull(dimension);
        }
    }

    public enum Stage { CANDIDATE, COMMITTED, RESOLVED, EXPIRED }
    public enum Relationship { HOSTILE, NON_HOSTILE, UNKNOWN }
    public enum Obstruction { CLEAR, BLOCK, SHIELD, OTHER_ENTITY, UNKNOWN }
    public enum Outcome { HIT, GEOMETRIC_AVOIDANCE, B_STEP_IMMUNE, HIGHER_IMMUNITY, BLOCKED, MISS, PROTECTED }
    public enum Evidence { UNCONFIRMED, AUTHORITATIVE, GEOMETRIC_COUNTERFACTUAL, PRE_IMMUNITY_COLLISION }
    public enum Precision { NORMAL, EXTREME }

    /** Geometry must use only immutable values captured on the server, never a live entity or level. */
    @FunctionalInterface
    public interface Geometry {
        boolean intersects(AABB playerBox);
    }

    public record Reach(AABB danger) implements Geometry {
        public Reach { Objects.requireNonNull(danger); }

        @Override
        public boolean intersects(AABB playerBox) {
            return danger.intersects(playerBox);
        }
    }

    /** A native Level-overload projectile segment with the adapter's entity hit margin. */
    public record Sweep(Vec3 from, Vec3 to, double inflation) implements Geometry {
        public Sweep {
            Objects.requireNonNull(from);
            Objects.requireNonNull(to);
            if (!Double.isFinite(inflation) || inflation < 0) throw new IllegalArgumentException("invalid margin");
        }

        @Override
        public boolean intersects(AABB playerBox) {
            return playerBox.inflate(inflation).clip(from, to).isPresent();
        }
    }

    /** Before is the counterfactual box without the verified active move. After is the actual decision box. */
    public record Movement(long tick, AABB before, AABB after, long bStepStartedTick) {
        public Movement(long tick, AABB before, AABB after) {
            this(tick, before, after, UNKNOWN_TICK);
        }

        public Movement {
            Objects.requireNonNull(before);
            Objects.requireNonNull(after);
        }
    }

    /** Raw provider evidence. Qualification for a dodge claim is checked by {@link ThreatLedger}. */
    public record Observation(UUID player, Relationship relationship, Obstruction obstruction,
                              Outcome outcome, Evidence evidence, @Nullable Movement movement,
                              long bStepStartedTick) {
        public Observation {
            Objects.requireNonNull(player);
            Objects.requireNonNull(relationship);
            Objects.requireNonNull(obstruction);
            Objects.requireNonNull(outcome);
            Objects.requireNonNull(evidence);
        }
    }

    public record Avoidance(Key key, UUID player, long decisionTick, long actionTick,
                            Outcome outcome, Precision precision) {}
}
