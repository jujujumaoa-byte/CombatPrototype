package dev.combatprototype.latency;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Bounded, server-owned damage journal. No world, health restoration or packet authority lives here. */
public final class DamageLedger<T> {
    public record Hit<T>(long id, long tick, double healthLoss, boolean fall, T context) {}

    /** Allocate at the first real damage write, then publish after the exact hurt call returns. */
    public static final class Allocation<T> {
        private final DamageLedger<T> owner;
        private final Object epoch;
        private final long id;
        private boolean used;
        private Allocation(DamageLedger<T> owner, Object epoch, long id) {
            this.owner = owner; this.epoch = epoch; this.id = id;
        }
        public long id() { return id; }
    }

    /** Opaque, single-use claim. Constructing an equal Hit cannot claim a real entry. */
    public static final class Reservation<T> {
        private final DamageLedger<T> owner;
        private final Hit<T> hit;
        private Reservation(DamageLedger<T> owner, Hit<T> hit) { this.owner = owner; this.hit = hit; }
        public Hit<T> hit() { return hit; }
    }
    private static final class Entry<T> {
        final Hit<T> hit;
        Reservation<T> reservation;
        boolean consumed;
        Entry(Hit<T> hit) { this.hit = hit; }
    }
    private final int retentionTicks;
    private final int capacity;
    private final Map<Long, Entry<T>> entries = new TreeMap<>();
    private Object epoch = new Object();
    private Reservation<T> pending;
    private long sequence;
    private long latestTick = -1;

    public DamageLedger(int retentionTicks, int capacity) {
        if (retentionTicks < 1 || capacity < 1) throw new IllegalArgumentException("Positive history limits required");
        this.retentionTicks = retentionTicks;
        this.capacity = capacity;
    }

    /** Zero ordinary loss is allowed for a separately verified absorption-only impact. */
    public Hit<T> record(long tick, double healthLoss, boolean fall, T context) {
        Objects.requireNonNull(context, "context");
        if (!valid(tick, healthLoss)) return null;
        return recordAllocated(allocateId(), tick, healthLoss, fall, context);
    }

    public Allocation<T> allocateId() {
        return sequence == Long.MAX_VALUE ? null : new Allocation<>(this, epoch, ++sequence);
    }

    public Hit<T> recordAllocated(Allocation<T> allocation, long tick, double healthLoss, boolean fall, T context) {
        Objects.requireNonNull(context, "context");
        if (allocation == null || allocation.owner != this || allocation.epoch != epoch || allocation.used
                || !valid(tick, healthLoss)) return null;
        allocation.used = true;
        prune(tick);
        Hit<T> hit = new Hit<>(allocation.id, tick, healthLoss, fall, context);
        entries.put(hit.id(), new Entry<>(hit));
        while (entries.size() > capacity) entries.remove(entries.keySet().iterator().next());
        invalidateEvictedClaim();
        return hit;
    }

    private boolean valid(long tick, double healthLoss) {
        return tick >= 0 && tick >= latestTick && Double.isFinite(healthLoss) && healthLoss >= 0;
    }

    /** Inclusive press-to-impact window; earliest tick wins and IDs break same-tick ties. */
    public List<Hit<T>> eligible(long inputTick, long now, int windowLast, int maxLate) {
        if (inputTick < 0 || now < inputTick || now < latestTick || windowLast < 0 || maxLate < 0
                || now - inputTick > maxLate) return List.of();
        prune(now);
        if (pending != null) return List.of();
        return entries.values().stream()
                .filter(entry -> !entry.consumed && entry.reservation == null)
                .map(entry -> entry.hit)
                .filter(hit -> hit.tick() >= inputTick && hit.tick() <= now && hit.tick() - inputTick <= windowLast)
                .sorted(Comparator.<Hit<T>>comparingLong(Hit::tick).thenComparingLong(Hit::id))
                .toList();
    }

    public Reservation<T> reserve(Hit<T> hit) {
        if (hit == null || pending != null) return null;
        Entry<T> entry = entries.get(hit.id());
        if (entry == null || entry.hit != hit || entry.consumed || entry.reservation != null) return null;
        entry.reservation = new Reservation<>(this, hit);
        pending = entry.reservation;
        return entry.reservation;
    }

    public boolean commit(Reservation<T> reservation) {
        Entry<T> entry = reservedEntry(reservation);
        if (entry == null) return false;
        entry.consumed = true;
        entry.reservation = null;
        pending = null;
        return true;
    }

    public boolean abort(Reservation<T> reservation) {
        Entry<T> entry = reservedEntry(reservation);
        if (entry == null) return false;
        entry.reservation = null;
        pending = null;
        return true;
    }

    /** Read-only proof that this exact server-owned hit completed its single-use claim. */
    public boolean isCommitted(Hit<T> hit) {
        if (hit == null) return false;
        Entry<T> entry = entries.get(hit.id());
        return entry != null && entry.hit == hit && entry.consumed;
    }

    /** Consume an exact linked consequence only after its owning hit committed; never a second claim. */
    public boolean consumeRelated(Hit<T> owner, Hit<T> related) {
        if (!isCommitted(owner) || owner == related || related == null || pending != null) return false;
        Entry<T> entry = entries.get(related.id());
        if (entry == null || entry.hit != related || entry.consumed || entry.reservation != null) return false;
        entry.consumed = true;
        return true;
    }

    private Entry<T> reservedEntry(Reservation<T> reservation) {
        if (reservation == null || reservation.owner != this || reservation != pending) return null;
        Entry<T> entry = entries.get(reservation.hit.id());
        return entry != null && !entry.consumed && entry.hit == reservation.hit && entry.reservation == reservation ? entry : null;
    }

    /** Includes consumed/reserved entries for diagnostics; never exposes mutable storage. */
    public List<Hit<T>> hits() {
        return entries.values().stream().map(entry -> entry.hit)
                .sorted(Comparator.<Hit<T>>comparingLong(Hit::tick).thenComparingLong(Hit::id)).toList();
    }

    public void prune(long now) {
        if (now < 0 || now < latestTick) return;
        latestTick = now;
        entries.values().removeIf(entry -> now - entry.hit.tick() > retentionTicks);
        invalidateEvictedClaim();
    }

    private void invalidateEvictedClaim() {
        if (pending != null && !entries.containsKey(pending.hit.id())) pending = null;
    }

    /** Keep the sequence and clock watermark so stale IDs and backwards times never become valid. */
    public void clear() { entries.clear(); pending = null; epoch = new Object(); }
}
