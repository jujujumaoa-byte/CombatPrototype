package dev.combatprototype.defense;

final class BasicParryTiming {
    static final int STARTUP_TICKS = 2, WINDOW_TICKS = 6, FAILURE_TICKS = 20, PHASE_TICKS = 60;
    private long startedAt = -1, failureReadyAt, phaseEndsAt;

    boolean open(long now) {
        if (window(now) || phased(now) || cooldownRemaining(now) > 0) return false;
        startedAt = now;
        return true;
    }

    boolean window(long now) { return startedAt >= 0 && now >= startedAt && now - startedAt < WINDOW_TICKS; }
    boolean startup(long now) { return window(now) && now - startedAt < STARTUP_TICKS; }
    boolean phased(long now) { return now < phaseEndsAt; }
    int windowRemaining(long now) { return window(now) ? (int) (startedAt + WINDOW_TICKS - now) : 0; }
    int phaseRemaining(long now) { return phased(now) ? (int) (phaseEndsAt - now) : 0; }
    int cooldownRemaining(long now) {
        long readyAt = !window(now) && startedAt >= 0 ? startedAt + FAILURE_TICKS : failureReadyAt;
        return (int) Math.max(0, readyAt - now);
    }

    void restoreCooldown(long readyAt) { failureReadyAt = readyAt; }

    boolean fail() {
        if (startedAt < 0) return false;
        failureReadyAt = startedAt + FAILURE_TICKS;
        startedAt = -1;
        return true;
    }

    boolean succeed(long now) {
        if (!window(now)) return false;
        startedAt = -1;
        failureReadyAt = 0;
        phaseEndsAt = now + PHASE_TICKS;
        return true;
    }

    boolean cancelPhase(long now) {
        boolean active = phased(now);
        phaseEndsAt = 0;
        return active;
    }
}
