package dev.combatprototype.aim;

/** Damped correction relative to the camera's own pose. All rates are per second. */
public final class SoftAimMotion {
    public record Offset(double yaw, double pitch) {}
    private double yaw, pitch;

    public Offset step(double deltaSeconds, double desiredYaw, double desiredPitch, double deadYaw, double deadPitch,
                       double yawSpeed, double pitchSpeed, double damping, boolean manual) {
        double dt = Math.clamp(deltaSeconds, 0, .1);
        double fraction = -Math.expm1(-dt / damping);
        double targetYaw = manual ? 0 : destination(yaw, desiredYaw, deadYaw, 26);
        double targetPitch = manual ? 0 : destination(pitch, desiredPitch, deadPitch, 16);
        yaw += Math.clamp((targetYaw - yaw) * fraction, -yawSpeed * dt, yawSpeed * dt);
        pitch += Math.clamp((targetPitch - pitch) * fraction, -pitchSpeed * dt, pitchSpeed * dt);
        return new Offset(yaw, pitch);
    }

    private static double destination(double offset, double desired, double dead, double maximum) {
        double error = desired - offset;
        if (Math.abs(error) <= dead) return offset;
        return Math.clamp(desired - Math.copySign(dead, error), -maximum, maximum);
    }

    public void reset() { yaw = 0; pitch = 0; }
    public boolean atRest() { return Math.abs(yaw) < .025 && Math.abs(pitch) < .025; }
}
