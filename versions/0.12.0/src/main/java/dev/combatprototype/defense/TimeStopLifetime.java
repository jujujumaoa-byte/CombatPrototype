package dev.combatprototype.defense;

import java.util.UUID;

/** Deadlines shared by the live time stop and standalone timing tests. */
public final class TimeStopLifetime {
    public static final int MAX_PERFORMANCE_TICKS = 100;

    private final long started;
    private final long expires;
    private final int attackEndTicks;
    private long attackExpires = Long.MAX_VALUE;
    private UUID performance;
    private long performanceStarted;
    private long performanceHoldUntil;
    private boolean stopped;

    public TimeStopLifetime(long started, int durationTicks, int attackEndTicks) {
        if (started < 0 || durationTicks <= 0 || attackEndTicks <= 0)
            throw new IllegalArgumentException("Positive time-stop durations and a nonnegative clock are required");
        this.started = started;
        expires = saturatingAdd(started, durationTicks);
        this.attackEndTicks = attackEndTicks;
    }

    public boolean activeAt(long now) {
        if (stopped || now < started) return false;
        // The performance endpoint stays alive through its single damage transaction. Missing that
        // exact tick expires the hold, so a delayed tick cannot apply damage after the scene ended.
        return performance == null ? now < Math.min(expires, attackExpires)
                : now >= performanceStarted && now <= performanceHoldUntil;
    }

    public int remainingTicks(long now) {
        if (!activeAt(now)) return 0;
        long deadline = performance == null ? Math.min(expires, attackExpires) : performanceHoldUntil;
        return (int) Math.min(Integer.MAX_VALUE, deadline - now);
    }

    public void effectiveAttack(long now) {
        if (performance == null && attackExpires == Long.MAX_VALUE && activeAt(now))
            attackExpires = saturatingAdd(now, attackEndTicks);
    }

    /** A successful release can reserve this lifetime once, strictly before either old deadline. */
    public boolean beginPerformance(long now, UUID instanceId, int durationTicks) {
        if (instanceId == null || performance != null || !activeAt(now)
                || durationTicks <= 0 || durationTicks > MAX_PERFORMANCE_TICKS
                || now > Long.MAX_VALUE - durationTicks) return false;
        performance = instanceId;
        performanceStarted = now;
        performanceHoldUntil = now + durationTicks;
        return true;
    }

    public boolean hasPerformance() { return performance != null; }
    public boolean ownsPerformance(UUID instanceId) { return performance != null && performance.equals(instanceId); }
    public void stop() { stopped = true; }

    private static long saturatingAdd(long start, long ticks) {
        try { return Math.addExact(start, ticks); }
        catch (ArithmeticException overflow) { return Long.MAX_VALUE; }
    }
}
