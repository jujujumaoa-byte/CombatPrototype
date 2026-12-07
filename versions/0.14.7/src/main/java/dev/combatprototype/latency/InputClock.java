package dev.combatprototype.latency;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;

/**
 * Converts the client's last received server-tick beacon to the server game clock.
 * The real protocol uses an echoed server tick, so independently running client
 * ticks and periodic vanilla time corrections cannot change the input coordinate.
 * All durations are game ticks; wall time and a nominal 50 ms tick never enter the model.
 * This is an estimate, not proof that an untrusted client really pressed a key.
 */
public final class InputClock {
    private static final int MAX_PENDING_PROBES = 128;
    private final long epoch;
    private final Map<Long, Long> pending = new LinkedHashMap<>();
    private long nextNonce = 1;
    private long earliestProbeTick = -1;
    private long lastAcceptedNonce;
    private long receivedAt;
    private long offset;
    private boolean ready;

    public InputClock(long epoch) {
        if (epoch <= 0) throw new IllegalArgumentException("epoch must be positive");
        this.epoch = epoch;
    }

    public long epoch() { return epoch; }
    public boolean ready() { return ready; }

    /**
     * Real network protocol: echo exactly the tick attached to this nonce. With
     * that coordinate the midpoint offset is half the measured server-tick RTT.
     * A malformed matching nonce is consumed and cannot later calibrate a clock.
     */
    public boolean acceptEchoReply(long replyEpoch, long nonce, long echoedServerTick,
                                   long serverReceivedTick, long maxRoundTripTicks) {
        if (replyEpoch != epoch || nonce <= 0) return false;
        Long sentAt = pending.get(nonce);
        if (sentAt == null) return false;
        if (echoedServerTick != sentAt) {
            pending.remove(nonce);
            return false;
        }
        return acceptReply(replyEpoch, nonce, echoedServerTick, serverReceivedTick, maxRoundTripTicks);
    }

    /** Retains several outstanding requests, so a high RTT cannot overwrite one. */
    public long issueProbe(long serverTick) {
        if (serverTick < 0) throw new IllegalArgumentException("negative server tick");
        if (nextNonce <= 0) throw new IllegalStateException("nonce exhausted; start a new epoch");
        long nonce = nextNonce;
        nextNonce = nonce == Long.MAX_VALUE ? 0 : nonce + 1;
        if (earliestProbeTick < 0) earliestProbeTick = serverTick;
        pending.put(nonce, serverTick);
        if (pending.size() > MAX_PENDING_PROBES) {
            Iterator<Long> oldest = pending.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
        return nonce;
    }

    /**
     * Coordinate-offset calculation. Production calls acceptEchoReply, which additionally
     * requires this coordinate to be the actual server tick attached to the nonce.
     * A matching nonce is consumed once, including malformed replies. Newer probes
     * cannot subsequently be replaced by an older, more delayed sample.
     */
    public boolean acceptReply(long replyEpoch, long nonce, long clientTick, long serverReceivedTick, long maxRoundTripTicks) {
        if (replyEpoch != epoch || nonce <= 0) return false;
        Long sentAt = pending.remove(nonce);
        if (sentAt == null || nonce <= lastAcceptedNonce || clientTick < 0 || serverReceivedTick < 0
                || maxRoundTripTicks < 0 || serverReceivedTick < sentAt
                || (ready && serverReceivedTick < receivedAt)) return false;
        long roundTrip = serverReceivedTick - sentAt; // Both operands are nonnegative and ordered.
        if (roundTrip > maxRoundTripTicks) return false;
        long midpoint = sentAt + roundTrip / 2; // No (sent + received) overflow.
        offset = midpoint - clientTick; // Difference of two nonnegative longs cannot overflow.
        lastAcceptedNonce = nonce;
        receivedAt = serverReceivedTick;
        ready = true;
        return true;
    }

    /** Rejects invalid/expired timestamps; a tolerated future estimate is clamped to receipt. */
    public OptionalLong map(long inputEpoch, long clientTick, long now, long maxLateTicks, long futureToleranceTicks) {
        if (!ready || inputEpoch != epoch || clientTick < 0 || now < receivedAt
                || maxLateTicks < 0 || futureToleranceTicks < 0) return OptionalLong.empty();
        final long mapped;
        try { mapped = Math.addExact(clientTick, offset); }
        catch (ArithmeticException overflow) { return OptionalLong.empty(); }
        // A client cannot attach this epoch before receiving its first probe. In
        // particular, a fresh dimension/respawn epoch cannot authorize older input.
        if (mapped < earliestProbeTick) return OptionalLong.empty();
        if (mapped <= now) {
            return now - mapped <= maxLateTicks ? OptionalLong.of(mapped) : OptionalLong.empty();
        }
        return mapped - now <= futureToleranceTicks ? OptionalLong.of(now) : OptionalLong.empty();
    }
}
