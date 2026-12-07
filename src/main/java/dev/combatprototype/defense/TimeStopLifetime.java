package dev.combatprototype.defense;

import dev.combatprototype.ultimate.BodyslamTimeline;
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
    private boolean formal, awaitingSuper, stopped;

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
        return (formal || now < Math.min(expires, attackExpires)) && (performance == null
                || now >= performanceStarted && now <= performanceHoldUntil);
    }

    public int remainingTicks(long now) {
        if (!activeAt(now)) return 0;
        long deadline = formal ? performanceHoldUntil : Math.min(Math.min(expires, attackExpires),
                performance == null ? Long.MAX_VALUE : performanceHoldUntil);
        return (int) Math.min(Integer.MAX_VALUE, deadline - now);
    }

    public void effectiveAttack(long now) {
        if (attackExpires == Long.MAX_VALUE && activeAt(now))
            attackExpires = saturatingAdd(now, attackEndTicks);
    }

    /** A successful release can reserve this lifetime once, strictly before either old deadline. */
    public boolean beginPerformance(long now, UUID instanceId, int durationTicks) {
        return durationTicks <= MAX_PERFORMANCE_TICKS && reserve(now, instanceId, durationTicks, true);
    }

    /** Identity reservation for the approach. Neither original deadline can be crossed. */
    public boolean beginApproach(long now, UUID id, int ticks) {
        return ticks <= MAX_PERFORMANCE_TICKS && reserve(now, id, ticks, false);
    }

    public boolean beginConfirmedBodyslam(long now, UUID id, BodyslamTimeline timing) {
        return reserve(now, id, timing.superImpact, true);
    }

    private boolean reserve(long now, UUID instanceId, int durationTicks, boolean ultimate) {
        if (instanceId == null || performance != null || !activeAt(now)
                || durationTicks <= 0 || now > Long.MAX_VALUE - durationTicks) return false;
        formal = ultimate; awaitingSuper=false;
        performance = instanceId;
        performanceStarted = now;
        performanceHoldUntil = now + durationTicks;
        return true;
    }

    /** Keep the victim and the source paired through the shared head strike, without extending any clock. */
    public boolean awaitSuperBranch(long now, UUID id, BodyslamTimeline timing) {
        long opening=performanceStarted;
        boolean atCue=now==performanceHoldUntil || timing==BodyslamTimeline.B && now==opening;
        if(formal || awaitingSuper || !ownsPerformance(id) || !activeAt(now) || !atCue
                || opening>Long.MAX_VALUE-timing.split)return false;
        awaitingSuper=true;
        performanceHoldUntil=opening+timing.split;
        return true;
    }
    /** First exclusively SUPER phase, after both counterable contacts. No caller-selected extension. */
    public boolean commitSuperBranch(long now, UUID id, BodyslamTimeline timing) {
        int remaining = timing.superImpact - timing.split;
        if(formal || !awaitingSuper || !ownsPerformance(id) || !activeAt(now) || now != performanceHoldUntil || now > Long.MAX_VALUE-remaining) return false;
        awaitingSuper=false; formal=true; performanceHoldUntil=now+remaining;
        return true;
    }
    public boolean release(UUID id) {
        if (!ownsPerformance(id)) return false;
        performance=null; formal=false; awaitingSuper=false; return true;
    }
    public boolean hasPerformance() { return performance != null; }
    public boolean ownsPerformance(UUID instanceId) { return performance != null && performance.equals(instanceId); }
    public void stop() { stopped = true; }

    private static long saturatingAdd(long start, long ticks) {
        try { return Math.addExact(start, ticks); }
        catch (ArithmeticException overflow) { return Long.MAX_VALUE; }
    }
}
