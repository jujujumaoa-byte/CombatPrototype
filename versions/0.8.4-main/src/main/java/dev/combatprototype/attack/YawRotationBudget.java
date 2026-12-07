package dev.combatprototype.attack;

/**
 * Per-slash cumulative horizontal rotation. Reversing direction never refunds consumed budget.
 * Client mouse hooks should submit every raw delta via applyDelta (including deltas over a full turn).
 * applyYaw handles consecutive wrapped packet samples, but cannot reconstruct unobserved full turns.
 * This utility does not alter pitch, synchronize packets, or start a slash. Own one instance per slash.
 */
public final class YawRotationBudget {
    public static final double DEFAULT_LIMIT_DEGREES = 45.0;
    private final double limit;
    private double yaw;
    private double consumed;

    public YawRotationBudget(double initialYaw) { this(initialYaw, DEFAULT_LIMIT_DEGREES); }

    public YawRotationBudget(double initialYaw, double limitDegrees) {
        requireFinite(initialYaw);
        requireFinite(limitDegrees);
        if (limitDegrees < 0) throw new IllegalArgumentException("Rotation budget must be nonnegative");
        yaw = wrap(initialYaw);
        limit = limitDegrees;
    }

    /** Consecutive wrapped directions; the shortest signed step across +/-180 is consumed. */
    public double applyYaw(double requestedYaw) {
        requireFinite(requestedYaw);
        // Normalize before subtraction so even finite extreme inputs cannot overflow that difference.
        return applyDelta(wrap(wrap(requestedYaw) - yaw));
    }

    /** Raw effective mouse motion, not merely its final direction; a 360-degree request still costs budget. */
    public double applyDelta(double requestedDelta) {
        requireFinite(requestedDelta);
        double applied = Math.copySign(Math.min(Math.abs(requestedDelta), remainingDegrees()), requestedDelta);
        consumed = Math.min(limit, consumed + Math.abs(applied));
        yaw = wrap(yaw + applied);
        return yaw;
    }

    public double yawDegrees() { return yaw; }
    public double consumedDegrees() { return consumed; }
    public double remainingDegrees() { return Math.max(0.0, limit - consumed); }

    private static double wrap(double angle) {
        double wrapped = Math.IEEEremainder(angle, 360.0);
        if (wrapped >= 180.0) wrapped -= 360.0;
        return wrapped == 0.0 ? 0.0 : wrapped;
    }
    private static void requireFinite(double angle) {
        if (!Double.isFinite(angle)) throw new IllegalArgumentException("Rotation must be finite");
    }
}
