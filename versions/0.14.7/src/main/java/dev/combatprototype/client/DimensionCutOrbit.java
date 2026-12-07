package dev.combatprototype.client;

/** Verified JSON polar track, rescaled to the configured performance duration. */
public final class DimensionCutOrbit {
    private static final DimensionCutCameraSpec SPEC = DimensionCutCameraSpec.load();
    public record Pose(double x, double y, double z, float yaw, float pitch) {}

    public static Pose sample(double x, double y, double z, float actorYaw, double elapsed, int duration) {
        if (duration <= 0) throw new IllegalArgumentException("Positive camera duration required");
        double tick = duration == 100 ? shotTime(elapsed) : Math.clamp(elapsed * 50 / duration, 0, 50);
        var position = world(SPEC.position(tick), x, y, z, actorYaw);
        var target = world(SPEC.target(), x, y, z, actorYaw);
        double dx = target.x() - position.x(), dy = target.y() - position.y(), dz = target.z() - position.z();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        return new Pose(position.x(), position.y(), position.z(), yaw, pitch);
    }

    // Retain the authored spatial track while giving each shot its own new timing.
    static double shotTime(double tick) {
        if (tick <= 24) return 4 * smooth(tick / 24);
        if (tick <= 74) {
            double t = tick - 24;
            double area = t < 5 ? rampArea(t) : t > 45 ? 45 - rampArea(50 - t) : t - 2.5;
            return 4 + 32 * area / 45;
        }
        if (tick <= 96) return 36 + 10 * smooth((tick - 74) / 22);
        return Math.clamp(46 + tick - 96, 46, 50);
    }

    private static double rampArea(double ticks) {
        double x = ticks / 5;
        return 5 * x * x * x * (1 - x / 2);
    }

    private static double smooth(double fraction) {
        double t = Math.clamp(fraction, 0, 1);
        return t * t * (3 - 2 * t);
    }

    static double verticalFov(double aspect) { return SPEC.verticalFov(aspect); }

    private static DimensionCutCameraSpec.Point world(DimensionCutCameraSpec.Point point, double x, double y, double z, float actorYaw) {
        double yaw = Math.toRadians(actorYaw), cos = Math.cos(yaw), sin = Math.sin(yaw);
        // Contract +X = caster right, -Y = forward, +Z = up. At MC yaw 0, forward is +Z and right is -X.
        return new DimensionCutCameraSpec.Point(x - point.x() * cos + point.y() * sin, y + point.z(),
                z - point.x() * sin - point.y() * cos);
    }
    private DimensionCutOrbit() {}
}
