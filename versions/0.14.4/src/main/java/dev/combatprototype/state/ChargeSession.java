package dev.combatprototype.state;

import java.util.Objects;

/** One physical button press, measured with authoritative server game ticks. */
public record ChargeSession(long token, ChargeKind kind, long startedTick) {
    public ChargeSession {
        Objects.requireNonNull(kind, "kind");
        if (kind == ChargeKind.NONE) {
            throw new IllegalArgumentException("A charge must have a weapon kind");
        }
    }

    public int elapsed(long now) {
        if (now <= startedTick) {
            return 0;
        }
        // Saturate both int overflow (long holds) and long subtraction overflow.
        long ticks = now - startedTick;
        return ticks < 0 || ticks > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) ticks;
    }

    public boolean isFull(long now, int threshold) {
        if (threshold <= 0) {
            throw new IllegalArgumentException("Charge threshold must be positive");
        }
        return elapsed(now) >= threshold;
    }
}
