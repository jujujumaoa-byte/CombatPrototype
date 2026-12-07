package dev.combatprototype.latency;

import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/** Bounded, conservative eligibility samples on one monotonic server game clock. */
public final class EligibilityTimeline {
    private final int retentionTicks;
    private final NavigableMap<Long, Boolean> observations = new TreeMap<>();
    private long latestTick = -1;

    public EligibilityTimeline(int retentionTicks) {
        if (retentionTicks < 1) throw new IllegalArgumentException("positive eligibility retention required");
        this.retentionTicks = retentionTicks;
    }

    /** Multiple observations in a tick are combined with AND, never overwritten with true. */
    public boolean observe(long tick, boolean eligible) {
        if (tick < 0 || tick < latestTick) return false;
        prune(tick);
        observations.merge(tick, eligible, (earlier, current) -> earlier && current);
        return true;
    }

    /** A floor sample remains authoritative until the next observed tick or a lifecycle clear. */
    public boolean eligibleAt(long tick, long now) {
        if (tick < 0 || now < tick || now < latestTick || now - tick > retentionTicks) return false;
        prune(now);
        Map.Entry<Long, Boolean> observation = observations.floorEntry(tick);
        return observation != null && observation.getValue();
    }

    public void prune(long now) {
        if (now < 0 || now < latestTick) return;
        latestTick = now;
        long boundary = now > retentionTicks ? now - retentionTicks : 0;
        // Preserve one older floor anchor for sparse samples, but never authorize an expired query.
        Map.Entry<Long, Boolean> anchor = observations.floorEntry(boundary);
        observations.headMap(boundary, false).clear();
        if (anchor != null) observations.put(anchor.getKey(), anchor.getValue());
    }

    public void clear() { observations.clear(); }
    int sampleCount() { return observations.size(); }
}
