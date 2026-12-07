package dev.combatprototype.input;

/** System.nanoTime receipt-time comparison; signed subtraction handles a monotonic counter wrapping. */
public final class DoubleTapWindow {
    public static boolean contains(long firstNanos, long secondNanos, int windowMillis) {
        long age = secondNanos - firstNanos;
        return windowMillis > 0 && age >= 0 && age <= (long) windowMillis * 1_000_000L;
    }
    private DoubleTapWindow() {}
}
