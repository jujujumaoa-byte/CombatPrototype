package dev.combatprototype.crossbow;

/** Server-time lock opportunities. Release advances this same schedule before consuming the session. */
public record CrossbowLockSchedule(int chargeTicks, int searchBeginTicks, int firstLockTicks, int intervalTicks) {
    public CrossbowLockSchedule {
        if (chargeTicks < 1 || searchBeginTicks < 0 || firstLockTicks < searchBeginTicks || intervalTicks < 1)
            throw new IllegalArgumentException("Invalid crossbow lock schedule");
    }

    public int opportunities(int elapsedTicks) {
        int capped = Math.min(Math.max(0, elapsedTicks), chargeTicks);
        return capped < firstLockTicks ? 0 : (int)Math.min(4L, 1L + ((long)capped - firstLockTicks) / intervalTicks);
    }

    public static int targetLimit(int multishotLevel) {
        return multishotLevel < 0 ? 1 : (int)Math.min(4L, (long)multishotLevel + 1);
    }
}
