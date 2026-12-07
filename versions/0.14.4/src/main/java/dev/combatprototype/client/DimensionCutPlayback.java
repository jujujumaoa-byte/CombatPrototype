package dev.combatprototype.client;

import dev.combatprototype.dimensioncut.DimensionCutSession;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Pure packet-order and lifetime policy shared by the client adapter and standalone JUnit. */
public final class DimensionCutPlayback {
    // Wire values mirror the public milestone contract without loading Minecraft in pure tests.
    public static final byte CHARGE_START = 0, CHARGE_PROGRESS = 1, CHARGE_FULL = 2, CHARGE_CANCEL = 3,
            CUT_START = 4, CUT_RESOLVE = 5, CUT_END = 6, CAMERA_STOP = 7;
    public static final byte NONE = 0, NORMAL = 1, PERFECT = 2;
    public record Frame(UUID instanceId, int ownerId, UUID ownerUuid, String dimension, UUID source,
                        long token, int sequence, byte stage, byte branch, long sessionStartTick, long startTick,
                        int elapsedTicks, int durationTicks, boolean cameraAudience) {
        public boolean perfectSettlement() {
            return stage == CUT_RESOLVE && branch == PERFECT
                    && durationTicks == DimensionCutSession.PERFECT_PERFORMANCE_TICKS;
        }
        public boolean terminal() { return stage == CHARGE_CANCEL || stage == CUT_END || stage == CAMERA_STOP || perfectSettlement(); }
        public boolean charging() { return stage <= CHARGE_FULL; }
        public boolean camera() { return branch == PERFECT && cameraAudience && !charging() && !terminal(); }
    }
    private record Seen(Frame frame, boolean closed) {}
    private final Map<UUID, Seen> seen = new HashMap<>();
    private Frame active;
    private long receivedAt;
    private long performanceLocalStart;

    public Frame active() { return active; }

    public static boolean valid(Frame frame) {
        if (frame.token <= 0 || frame.sequence <= 0 || frame.stage < CHARGE_START || frame.stage > CAMERA_STOP
                || frame.branch < NONE || frame.branch > PERFECT || frame.sessionStartTick < 0
                || frame.startTick < frame.sessionStartTick || frame.elapsedTicks < 0 || frame.durationTicks <= 0) return false;
        if (frame.charging() || frame.stage == CHARGE_CANCEL)
            return frame.branch == NONE && frame.durationTicks == DimensionCutSession.CHARGE_TICKS && !frame.cameraAudience
                    && frame.startTick == frame.sessionStartTick;
        if (frame.perfectSettlement() && frame.elapsedTicks != frame.durationTicks) return false;
        return frame.branch != NONE && frame.durationTicks <= 100
                && frame.elapsedTicks <= frame.durationTicks && (frame.branch == PERFECT || !frame.cameraAudience);
    }

    /** serverTick is a received server beacon, or -1 when no clock handshake is available. */
    public boolean accept(Frame frame, long now, long serverTick, boolean localOwner) {
        if (!valid(frame)) return false;
        if (active != null && active.instanceId.equals(frame.instanceId) && !active.ownerUuid.equals(frame.ownerUuid)) return false;
        Seen previous = seen.get(frame.ownerUuid);
        boolean same = previous != null && previous.frame.instanceId.equals(frame.instanceId);
        if (previous != null) {
            Frame last = previous.frame;
            if (frame.sessionStartTick < last.sessionStartTick
                    || frame.sessionStartTick == last.sessionStartTick && frame.token < last.token) return false;
            if (same) {
                if (frame.token != last.token || frame.sessionStartTick != last.sessionStartTick
                        || frame.ownerId != last.ownerId || !frame.source.equals(last.source)
                        || !frame.dimension.equals(last.dimension) || frame.sequence <= last.sequence
                        || previous.closed && !frame.terminal() || !last.charging() && frame.charging()) return false;
                if (!last.charging() && (frame.branch != last.branch || frame.startTick != last.startTick
                        || frame.durationTicks != last.durationTicks || frame.cameraAudience != last.cameraAudience)) return false;
                if (last.stage == CUT_RESOLVE && frame.stage == CUT_START
                        || frame.charging() && frame.elapsedTicks < last.elapsedTicks) return false;
            } else if (frame.sessionStartTick == last.sessionStartTick && frame.token == last.token) return false;
        }
        if (frame.terminal()) {
            if (frame.perfectSettlement() && (!same || active == null || active.charging()
                    || !active.instanceId.equals(frame.instanceId) || previous.closed)) return false;
            seen.put(frame.ownerUuid, new Seen(frame, true));
            if (active != null && active.instanceId.equals(frame.instanceId)) active = null;
            return true;
        }
        if (previous != null && !same && frame.stage != CHARGE_START && frame.stage != CUT_START) return false;
        if ((active == null || !active.instanceId.equals(frame.instanceId))
                && frame.stage != CHARGE_START && frame.stage != CUT_START) return false;
        if (frame.charging() && !localOwner || frame.stage == CUT_START && !localOwner && !frame.camera()) return false;
        long elapsed = frame.elapsedTicks;
        if (serverTick >= frame.startTick) elapsed = Math.max(elapsed, serverTick - frame.startTick);
        if (frame.stage == CUT_START && elapsed >= frame.durationTicks) {
            seen.put(frame.ownerUuid, new Seen(frame, true));
            return false;
        }
        if (active != null && !active.instanceId.equals(frame.instanceId)) {
            // A local perfect release may preempt a remote scene. Other scenes keep their first owner.
            if (!(localOwner && frame.camera())) {
                seen.put(frame.ownerUuid, new Seen(frame, true));
                return false;
            }
            close();
        }
        if (frame.stage == CUT_START) {
            // Duplicate starts with a newer sequence cannot renew the local hard deadline.
            if (active == null || active.charging()) performanceLocalStart = now - elapsed;
        }
        active = frame;
        receivedAt = now;
        seen.put(frame.ownerUuid, new Seen(frame, false));
        return true;
    }

    public double elapsed(long now, float partialTick) {
        if (active == null) return 0;
        if (active.charging()) return active.elapsedTicks;
        return Math.max(0, Math.min(active.durationTicks, now - performanceLocalStart + partialTick));
    }

    public boolean tick(long now, boolean lifecycleValid) {
        if (active == null) return false;
        boolean timedOut = active.charging() ? now - receivedAt >= 30
                : now - performanceLocalStart >= active.durationTicks + 10L;
        if (lifecycleValid && now >= receivedAt && !timedOut) return false;
        close();
        return true;
    }

    /** Preserve tombstones through death, level replacement and local timeouts. */
    public void close() {
        if (active != null) {
            Seen last = seen.get(active.ownerUuid);
            if (last == null || last.frame.instanceId.equals(active.instanceId))
                seen.put(active.ownerUuid, new Seen(active, true));
        }
        active = null;
    }

    public void disconnect() { close(); seen.clear(); }
}
