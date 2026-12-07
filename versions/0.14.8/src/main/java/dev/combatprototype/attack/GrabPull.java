package dev.combatprototype.attack;

import dev.combatprototype.aim.CombatAim;

import dev.combatprototype.defense.SafeDodge;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Reuses the tested full-body sweep. Pulls horizontally, retaining real gravity and world collisions. */
final class GrabPull {
    static Vec3 anchor(ServerPlayer player, LivingEntity target) {
        double yaw = Math.toRadians(CombatAim.yaw(player));
        Vec3 forward = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
        Vec3 left = new Vec3(Math.cos(yaw), 0, Math.sin(yaw));
        double spacing = Math.max(1.25, (player.getBbWidth() + target.getBbWidth()) * .5 + .25);
        return player.position().add(forward.scale(spacing)).add(left.scale(.25));
    }
    static boolean reachable(LivingEntity target, Vec3 anchor) {
        if (target.isPassenger() || target.isVehicle()) return false;
        Vec3 delta = horizontal(anchor.subtract(target.position()));
        Vec3 safe = SafeDodge.destination(target, target.position(), delta);
        return horizontal(safe.subtract(target.position().add(delta))).lengthSqr() < 1.0E-6;
    }
    static boolean step(LivingEntity target, Vec3 anchor, int stepsLeft) {
        if (target.isPassenger() || target.isVehicle()) return false;
        Vec3 delta = horizontal(anchor.subtract(target.position())).scale(1.0 / Math.max(1, stepsLeft));
        Vec3 safe = SafeDodge.destination(target, target.position(), delta);
        if (horizontal(safe.subtract(target.position().add(delta))).lengthSqr() > 1.0E-6) return false;
        if (target instanceof ServerPlayer player)
            player.connection.teleport(safe.x, safe.y, safe.z, player.getYRot(), player.getXRot());
        else target.setPos(safe);
        return true;
    }
    private static Vec3 horizontal(Vec3 v) { return new Vec3(v.x, 0, v.z); }
    private GrabPull() {}
}
