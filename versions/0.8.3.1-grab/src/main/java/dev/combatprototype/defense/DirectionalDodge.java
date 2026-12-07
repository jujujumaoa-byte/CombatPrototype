package dev.combatprototype.defense;

/** Converts bounded local input to a fixed horizontal distance; diagonal input never adds range. */
public final class DirectionalDodge {
    public record Motion(double x, double z) {}

    public static Motion request(float forward, float left, float yaw, double distance) {
        if (!Float.isFinite(forward) || !Float.isFinite(left) || !Float.isFinite(yaw)
                || Math.abs(forward) > 1 || Math.abs(left) > 1
                || !Double.isFinite(distance) || distance <= 0) return null;
        double length = Math.hypot(forward, left);
        if (length < 1.0E-6) return null;
        double angle = Math.toRadians(yaw), scale = distance / length;
        return new Motion((left * Math.cos(angle) - forward * Math.sin(angle)) * scale,
                (forward * Math.cos(angle) + left * Math.sin(angle)) * scale);
    }

    private DirectionalDodge() {}
}
