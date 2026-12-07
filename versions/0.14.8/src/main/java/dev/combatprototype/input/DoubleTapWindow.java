package dev.combatprototype.input;

/** Inclusive boundaries for pairs of independent presses. */
public final class DoubleTapWindow {
    public static final long DERIVED_NANOS = 1_000_000_000L;

    public static boolean containsDerived(long firstReceiptNanos, long secondReceiptNanos) {
        long elapsed = secondReceiptNanos - firstReceiptNanos;
        return elapsed >= 0 && elapsed <= DERIVED_NANOS;
    }
    private DoubleTapWindow() {}
}
