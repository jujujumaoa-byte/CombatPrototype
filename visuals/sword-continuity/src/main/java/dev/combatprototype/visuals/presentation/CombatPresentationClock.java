package dev.combatprototype.visuals.presentation;

import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;

/** Receive clock for presentation. Only a verified Core sample advances the real tick. */
public final class CombatPresentationClock {
    private static final long NORMAL_TICK = TimeUnit.MILLISECONDS.toNanos(50);
    private static final long MIN_SILENCE = TimeUnit.MILLISECONDS.toNanos(250);
    private static final long MAX_SILENCE = TimeUnit.SECONDS.toNanos(2);
    static final long UNSET = Long.MIN_VALUE;

    public enum Status { VERIFIED, UNKNOWN }

    public record Sample(Status status, OptionalLong verifiedTick, double decorativeSubtick) {
        /** A negative deadline represents an unknown cooldown. */
        public OptionalLong remainingTicks(long endTickExclusive) {
            return status == Status.VERIFIED && endTickExclusive >= 0
                    ? OptionalLong.of(Math.max(0, endTickExclusive - verifiedTick.orElseThrow()))
                    : OptionalLong.empty();
        }
    }

    private long tick = UNSET;
    private long receivedAt;
    private long pulseSequence = UNSET;
    private long pulseTick = UNSET;
    private long pulseReceivedAt;
    private long cadence = NORMAL_TICK;
    private boolean known;

    /** Adapt promptly to slow ticks and recover gradually after a burst of queued pulses. */
    boolean pulse(long sequence, long serverTick, long now) {
        if (sequence <= pulseSequence || serverTick <= pulseTick) return false;
        if (pulseTick != UNSET) {
            long interval = Math.min(MAX_SILENCE, now - pulseReceivedAt);
            long perTick = Math.max(NORMAL_TICK, interval / (serverTick - pulseTick));
            cadence = Math.max(perTick, cadence - (cadence - NORMAL_TICK) / 8);
        }
        pulseSequence = sequence;
        pulseTick = serverTick;
        verify(serverTick, now);
        pulseReceivedAt = now;
        return true;
    }

    void verify(long serverTick, long now) {
        if (serverTick <= tick) return;
        tick = serverTick;
        receivedAt = now;
        known = true;
    }

    boolean expire(long now) {
        if (!known || now - receivedAt < silenceLimit()) return false;
        known = false;
        return true;
    }

    Sample sample(long now) {
        if (!known || now - receivedAt >= silenceLimit()) {
            return new Sample(Status.UNKNOWN, OptionalLong.empty(), 0);
        }
        double decorativeSubtick = Math.clamp((double) (now - receivedAt) / cadence, 0, 1);
        return new Sample(Status.VERIFIED, OptionalLong.of(tick), decorativeSubtick);
    }

    private long silenceLimit() {
        return Math.clamp(cadence * 4, MIN_SILENCE, MAX_SILENCE);
    }

    long verifiedTick() {
        return tick;
    }

    long pulseSequence() {
        return pulseSequence;
    }

    void reset(boolean sameSession) {
        tick = pulseTick = UNSET;
        if (!sameSession) pulseSequence = UNSET;
        cadence = NORMAL_TICK;
        known = false;
    }
}
