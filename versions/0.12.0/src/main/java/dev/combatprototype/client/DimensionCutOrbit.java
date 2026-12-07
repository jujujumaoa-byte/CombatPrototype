package dev.combatprototype.client;

/** Verified JSON polar track, rescaled to the configured performance duration. */
public final class DimensionCutOrbit {
    private static final DimensionCutCameraSpec SPEC = DimensionCutCameraSpec.load();
    public record Pose(double x, double y, double z, float yaw, float pitch) {}

    public static Pose sample(double x, double y, double z, float actorYaw, double elapsed, int duration) {
        if (duration <= 0) throw new IllegalArgumentException("Positive camera duration required");
        double tick = Math.clamp(elapsed * 50 / duration, 0, 50);
        var position = world(SPEC.position(tick), x, y, z, actorYaw);
        var target = world(SPEC.target(), x, y, z, actorYaw);
        double dx = target.x() - position.x(), dy = target.y() - position.y(), dz = target.z() - position.z();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        return new Pose(position.x(), position.y(), position.z(), yaw, pitch);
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
