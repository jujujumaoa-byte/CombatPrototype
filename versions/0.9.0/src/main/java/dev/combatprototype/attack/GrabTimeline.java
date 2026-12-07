package dev.combatprototype.attack;

/** Immutable per-grab schedule. A reload cannot move an already reserved damage node. */
public record GrabTimeline(int firstHitDelayTicks, int intervalTicks, int windupTicks, int pullTicks, int punchCount) {
    public GrabTimeline {
        if (firstHitDelayTicks < 0 || intervalTicks < 1 || windupTicks < 1 || pullTicks < 0 || punchCount < 1 || punchCount > 16)
            throw new IllegalArgumentException("Invalid grab schedule");
        windupTicks = Math.min(windupTicks, intervalTicks);
        firstHitDelayTicks = Math.max(firstHitDelayTicks, Math.addExact(pullTicks, windupTicks));
    }
    public long hitAt(int oneBasedIndex) {
        if (oneBasedIndex < 1 || oneBasedIndex > punchCount) throw new IllegalArgumentException("Invalid punch index");
        return firstHitDelayTicks + (long)(oneBasedIndex - 1) * intervalTicks;
    }
    public long windupAt(int oneBasedIndex) { return hitAt(oneBasedIndex) - windupTicks; }
    public long durationTicks() { return hitAt(punchCount); }
}
