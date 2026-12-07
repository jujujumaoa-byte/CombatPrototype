package dev.combatprototype.threat;

import dev.combatprototype.threat.ThreatEvent.Key;
import dev.combatprototype.threat.ThreatEvent.Movement;
import dev.combatprototype.threat.ThreatEvent.Observation;
import dev.combatprototype.threat.ThreatEvent.Outcome;
import dev.combatprototype.threat.ThreatEvent.Source;
import dev.combatprototype.threat.ThreatEvent.Stage;
import java.util.Objects;
import java.util.function.LongSupplier;
import javax.annotation.Nullable;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Contract only. A source-specific server adapter owns one instance for the lifetime of one native attack. */
public final class PersistentThreats {
    private static final Direction.Axis[] AXES = Direction.Axis.values();

    private final ThreatLedger ledger;
    private final Source source;
    private final LongSupplier serverTick;
    @Nullable private Phase phase;
    private boolean opening;
    private boolean closed;

    private record Phase(Key key, long tellSequence, long decisionTick, long lastActiveTick, Shape geometry) {}

    PersistentThreats(ThreatLedger ledger, Source source, LongSupplier serverTick) {
        this.ledger = Objects.requireNonNull(ledger);
        this.source = Objects.requireNonNull(source);
        this.serverTick = Objects.requireNonNull(serverTick);
        if (source.attacker() == null) throw new IllegalArgumentException("persistent threat requires an identified attacker");
    }

    /** Bind to a native attack with a dedicated adapter ID and a verified server-side tell and decision. */
    public static PersistentThreats forNativeAttack(MinecraftServer server, Source source) {
        return new PersistentThreats(ThreatEvents.ledger(server), source, () -> {
            if (!server.isSameThread()) throw new IllegalStateException("Persistent threats require the server thread");
            return ThreatEvents.now(server);
        });
    }

    /**
     * Open on a readable tell with fixed geometry. Advance the sequence only for an independent native tell
     * after the prior phase ends while its decision is still retained by the ledger.
     */
    @Nullable
    public Key openTell(long tellSequence, long decisionTick, long lastActiveTick, Shape geometry) {
        long now = serverTick.getAsLong();
        Phase prior = phase;
        if (closed || opening || !ledger.isAdapterEnabled(source.adapter()) || now < 0 || tellSequence < 0
                || decisionTick <= now || lastActiveTick < decisionTick
                || (prior != null && (tellSequence <= prior.tellSequence() || now <= prior.lastActiveTick()))) {
            return null;
        }
        Objects.requireNonNull(geometry);

        opening = true;
        try {
            Key key = prior == null ? ledger.candidate(source, null, now) : ledger.nextPhase(prior.key(), null, now);
            if (key == null) return null;
            boolean committed = !closed && ledger.commit(key, now, decisionTick, geometry);
            if (!committed || closed || !inStage(key, Stage.COMMITTED)) {
                ledger.expire(key, now);
                return null;
            }
            phase = new Phase(key, tellSequence, decisionTick, lastActiveTick, geometry);
            return key;
        } finally {
            opening = false;
        }
    }

    /**
     * Submit the native decision once with the full applicable player batch in the source dimension.
     * The adapter verifies hostility, obstruction, protection, movement and actual outcomes at the decision.
     * The movement's after box must reflect the player at the decision. Call from the verified native phase hook.
     */
    public boolean resolveDecision(Key key, Shape nativeGeometry, Observation... observations) {
        long now = serverTick.getAsLong();
        Phase current = phase;
        if (closed || current == null || !current.key().equals(key) || now != current.decisionTick()
                || !current.geometry().equals(nativeGeometry) || observations == null || !inStage(key, Stage.COMMITTED)) {
            return false;
        }
        for (Observation observation : observations) {
            if (!validObservation(observation, now)) return false;
        }
        return ledger.resolve(key, now, current.geometry(), observations) && inStage(key, Stage.RESOLVED);
    }

    public void cancel() {
        long now = serverTick.getAsLong();
        closed = true;
        if (phase != null) ledger.expire(phase.key(), now);
    }

    /** Revoke this adapter's phases. Re-enabling through the ledger requires a fresh native attack. */
    public void disable() {
        long now = serverTick.getAsLong();
        closed = true;
        ledger.setAdapterEnabled(source.adapter(), false, now);
    }

    private boolean inStage(Key key, Stage stage) {
        return ledger.event(key).map(event -> event.stage() == stage).orElse(false);
    }

    private static boolean validObservation(@Nullable Observation observation, long now) {
        if (observation == null) return false;
        Movement movement = observation.movement();
        return movement == null || (validBox(movement.before()) && validBox(movement.after())
                && (observation.outcome() != Outcome.B_STEP_IMMUNE || movement.tick() == now));
    }

    public sealed interface Shape extends ThreatEvent.Geometry permits Ray, Area, Blast {}

    /** A closed, finite line segment for an adapter whose native hit shape matches it. */
    public record Ray(Vec3 from, Vec3 to) implements Shape {
        public Ray {
            if (!validPoint(from) || !validPoint(to) || (from.x == to.x && from.y == to.y && from.z == to.z)) {
                throw new IllegalArgumentException("invalid ray segment");
            }
            from = new Vec3(from.x, from.y, from.z);
            to = new Vec3(to.x, to.y, to.z);
        }

        @Override
        public boolean intersects(AABB playerBox) {
            double entry = 0;
            double exit = 1;
            for (Direction.Axis axis : AXES) {
                double start = from.get(axis);
                double delta = to.get(axis) - start;
                double min = axis.choose(playerBox.minX, playerBox.minY, playerBox.minZ);
                double max = axis.choose(playerBox.maxX, playerBox.maxY, playerBox.maxZ);
                if (delta == 0) {
                    if (start < min || start > max) return false;
                    continue;
                }
                double near = (min - start) / delta;
                double far = (max - start) / delta;
                entry = Math.max(entry, Math.min(near, far));
                exit = Math.min(exit, Math.max(near, far));
                if (entry > exit) return false;
            }
            return true;
        }
    }

    public record Area(AABB bounds) implements Shape {
        public Area {
            if (!validBox(bounds)) throw new IllegalArgumentException("invalid area bounds");
            bounds = new AABB(bounds.minX, bounds.minY, bounds.minZ, bounds.maxX, bounds.maxY, bounds.maxZ);
        }

        @Override
        public boolean intersects(AABB playerBox) {
            return bounds.intersects(playerBox);
        }
    }

    /** A spherical hit volume. The adapter supplies its verified radius and native exposure evidence. */
    public record Blast(Vec3 center, double radius) implements Shape {
        public Blast {
            if (!validPoint(center) || !validCoordinate(radius) || radius <= 0) {
                throw new IllegalArgumentException("invalid blast bounds");
            }
            center = new Vec3(center.x, center.y, center.z);
        }

        @Override
        public boolean intersects(AABB playerBox) {
            double dx = distance(center.x, playerBox.minX, playerBox.maxX);
            double dy = distance(center.y, playerBox.minY, playerBox.maxY);
            double dz = distance(center.z, playerBox.minZ, playerBox.maxZ);
            return Math.hypot(Math.hypot(dx, dy), dz) <= radius;
        }

        private static double distance(double value, double min, double max) {
            return Math.max(0, Math.max(min - value, value - max));
        }
    }

    private static boolean validBox(AABB box) {
        return validCoordinate(box.minX) && validCoordinate(box.minY) && validCoordinate(box.minZ)
                && validCoordinate(box.maxX) && validCoordinate(box.maxY) && validCoordinate(box.maxZ)
                && box.minX < box.maxX && box.minY < box.maxY && box.minZ < box.maxZ;
    }

    private static boolean validPoint(Vec3 point) {
        return validCoordinate(point.x) && validCoordinate(point.y) && validCoordinate(point.z);
    }

    private static boolean validCoordinate(double value) {
        return Math.abs(value) <= Level.MAX_LEVEL_SIZE;
    }
}
