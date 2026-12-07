package dev.combatprototype.rage;

import dev.combatprototype.rage.MonsterRage.Move;
import dev.combatprototype.rage.MonsterRage.PressureGate;
import dev.combatprototype.rage.MonsterRage.Tier;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class RageState {
    static final int DECAY_GRACE_TICKS = 60;
    static final int REPEAT_EXPIRY_TICKS = 200;
    static final double DECAY_PER_TICK = 0.5;

    record Credit(double multiplier, boolean fullEdge) {}
    private record Repeat(Move move, int count, long tick) {}

    private final Tier tier;
    private final Map<UUID, Repeat> repeats = new HashMap<>();
    private PressureGate gate = PressureGate.OPEN;
    private double rage;
    private long lastPressureTick = -1;
    private long decayAfter;
    private long updatedAt;

    RageState(Tier tier, long tick) {
        this.tier = tier;
        updatedAt = tick;
        decayAfter = tick;
    }

    void advance(long tick) {
        if (tick <= updatedAt) return;
        if (gate == PressureGate.OPEN) {
            long decayTicks = Math.max(0, tick - Math.max(updatedAt, decayAfter));
            rage = Math.max(0, rage - decayTicks * DECAY_PER_TICK);
        } else if (decayAfter > updatedAt) {
            decayAfter += tick - updatedAt;
        }
        updatedAt = tick;
        repeats.values().removeIf(repeat -> tick - repeat.tick() >= REPEAT_EXPIRY_TICKS);
    }

    Credit press(UUID player, Move move, double baseRage, long tick) {
        advance(tick);
        if (gate != PressureGate.OPEN) return null;
        Repeat previous = repeats.get(player);
        int count = previous != null && previous.move() == move ? Math.min(previous.count() + 1, 6) : 1;
        repeats.put(player, new Repeat(move, count, tick));
        double multiplier = (4 + count) / 5.0;
        boolean wasFull = rage >= tier.cap();
        rage = Math.min(tier.cap(), rage + baseRage * multiplier);
        lastPressureTick = tick;
        decayAfter = tick + DECAY_GRACE_TICKS;
        return new Credit(multiplier, !wasFull && rage >= tier.cap());
    }

    void setGate(PressureGate gate, long tick) {
        advance(tick);
        this.gate = gate;
    }

    boolean interrupt(long tick) {
        if (gate != PressureGate.WARNING_LOCK) return false;
        setGate(PressureGate.OPEN, tick);
        rage = tier.cap() * 0.4;
        return true;
    }

    boolean revolt(long tick) {
        if (gate != PressureGate.WARNING_LOCK) return false;
        setGate(PressureGate.SUPERARMOR, tick);
        rage = 0;
        return true;
    }

    boolean counterbreak(long tick) {
        if (gate != PressureGate.SUPERARMOR) return false;
        setGate(PressureGate.OPEN, tick);
        rage = 0;
        return true;
    }

    int ordinaryTicks(int baseTicks) {
        return gate == PressureGate.OPEN ? ordinaryTicks(tier, rage, baseTicks) : 0;
    }

    static int ordinaryTicks(Tier tier, double rage, int baseTicks) {
        if (baseTicks <= 0) return 0;
        double tierScale = tier == Tier.HEAVY ? 0.6 : 1.0;
        return (int) Math.round(baseTicks * tierScale * staggerFactor(rage / tier.cap()));
    }

    static double staggerFactor(double ratio) {
        if (ratio <= 0.25) return 1;
        if (ratio <= 0.50) return interpolate(ratio, 0.25, 1, 0.50, 0.80);
        if (ratio <= 0.75) return interpolate(ratio, 0.50, 0.80, 0.75, 0.50);
        if (ratio <= 0.90) return interpolate(ratio, 0.75, 0.50, 0.90, 0.25);
        if (ratio < 1) return interpolate(ratio, 0.90, 0.25, 1, 0);
        return 0;
    }

    private static double interpolate(double ratio, double start, double from, double end, double to) {
        return from + (to - from) * ((ratio - start) / (end - start));
    }

    Tier tier() { return tier; }
    PressureGate gate() { return gate; }
    double rage() { return rage; }
    long lastPressureTick() { return lastPressureTick; }
    int repeatingPlayers() { return repeats.size(); }
    boolean idle() { return gate == PressureGate.OPEN && rage == 0 && repeats.isEmpty(); }
}
