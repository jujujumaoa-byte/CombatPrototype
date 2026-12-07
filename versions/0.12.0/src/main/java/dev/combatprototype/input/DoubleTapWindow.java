package dev.combatprototype.input;

/** Inclusive double-tap boundaries. The time-stop grab retains its established millisecond window. */
public final class DoubleTapWindow {
    public static boolean contains(long firstNanos, long secondNanos, int windowMillis) {
        long age = secondNanos - firstNanos;
        return windowMillis > 0 && age >= 0 && age <= (long) windowMillis * 1_000_000L;
    }
    public static boolean containsTicks(long firstTick, long secondTick, int windowTicks) {
        return windowTicks > 0 && firstTick >= 0 && secondTick >= firstTick && secondTick - firstTick <= windowTicks;
    }
    private DoubleTapWindow() {}
}
