package dev.combatprototype.state;

/** Mutable progress of one melee press; the first full tick stays fixed until that press is consumed. */
public final class ChargeProgress {
    private final int required;
    private int progress;
    private long lastTick;
    private long fullAt = -1;

    public ChargeProgress(int required, long startTick) {
        if (required <= 0 || startTick < 0) throw new IllegalArgumentException("Invalid charge threshold or start tick");
        this.required = required;
        lastTick = startTick;
    }

    public void pause(long now,int ticks) { advance(now); if (!full() && ticks>0) lastTick=Math.max(lastTick,now+ticks); }

    public int required() { return required; }
    public boolean full() { return fullAt >= 0; }
    public long fullAt() { return fullAt; }

    public int advance(long now) {
        if (full() || now <= lastTick) return progress;
        int gained = (int)Math.min(required - progress, now - lastTick);
        progress += gained;
        if (progress == required) fullAt = lastTick + gained;
        lastTick = now;
        return progress;
    }

    /** Advance the ordinary tick first, then apply a single confirmed hit without moving the clock. */
    public boolean adjustOnHit(long now, int delta) {
        advance(now);
        if (full() || now < lastTick) return false;
        int before = progress;
        progress = (int)Math.clamp((long)progress + delta, 0, required);
        if (progress == required) fullAt = now;
        return progress != before;
    }

    public boolean holdExpired(long now, int holdTicks) {
        return full() && now >= fullAt && now - fullAt >= holdTicks;
    }
}
