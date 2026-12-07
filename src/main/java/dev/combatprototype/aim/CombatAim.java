package dev.combatprototype.aim;

import dev.combatprototype.config.CombatConfig;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** A validated input direction scoped to its original action. It never changes the player's physical yaw. */
public final class CombatAim {
    public record Direction(Vec3 unit, float yaw, float pitch) {}
    private record Active(ServerPlayer player, Direction direction) {}
    private static final ThreadLocal<Active> CURRENT = new ThreadLocal<>();

    public static Direction resolve(ServerPlayer player, AimGeometry.View view, Vec3 lockedPoint) {
        if (!CombatConfig.COMBAT_AIM_ENABLED.get() || view == null || !view.valid() || !player.isAlive()
                || player.isRemoved() || player.isSpectator() || player.containerMenu != player.inventoryMenu) return null;
        Vec3 camera = AimGeometry.cameraOrigin(player, view);
        Vec3 eye = player.getEyePosition();
        // A position correction can move the proposed shoulder through terrain on this tick.
        // In that case use the real eye for the ray so the player can still aim after an abrupt move.
        if (camera == null) camera = eye;
        Vec3 point = lockedPoint != null ? lockedPoint : AimGeometry.crosshair(player, camera, view.look()).position();
        Vec3 toward = point.subtract(eye);
        // The screen can intersect the player's own immediate space in a tight third-person camera.
        // Convergence toward a point at or behind the attack origin must not reverse the intended swing.
        if (toward.lengthSqr() < .16 || toward.dot(view.look()) < .1) toward = view.look();
        Vec3 unit = toward.normalize();
        return new Direction(unit, unit.horizontalDistanceSqr() < 1.0E-7 ? view.yaw() : AimGeometry.yaw(unit), AimGeometry.pitch(unit));
    }

    public static Direction current(ServerPlayer player) {
        Active active = CURRENT.get();
        return active != null && active.player == player ? active.direction : null;
    }

    public static Vec3 look(ServerPlayer player) {
        Direction direction = current(player);
        return direction == null ? player.getLookAngle() : direction.unit();
    }

    public static float yaw(ServerPlayer player) {
        Direction direction = current(player);
        return direction == null ? player.getYRot() : direction.yaw();
    }

    public static float pitch(ServerPlayer player) {
        Direction direction = current(player);
        return direction == null ? player.getXRot() : direction.pitch();
    }

    public static void run(ServerPlayer player, Direction direction, Runnable action) {
        Active previous = CURRENT.get();
        if (direction == null && previous == null) { action.run(); return; }
        CURRENT.set(new Active(player, direction));
        try { action.run(); }
        finally {
            if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
        }
    }

    private CombatAim() {}
}
