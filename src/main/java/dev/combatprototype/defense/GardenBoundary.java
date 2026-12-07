package dev.combatprototype.defense;

import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;

/** Clears the sphere along traversable horizontal paths while preserving the world's collision shapes. */
final class GardenBoundary {
    private static final double MARGIN = .28, MIN_MOVE = .025;
    private static final int[] ANGLES = {0, 25, -25, 50, -50, 75, -75, 105, -105};

    static final class Push extends EntityTeleportEvent {
        private Push(Entity entity, Vec3 to) { super(entity, to.x, to.y, to.z); }
    }

    static boolean intersects(Vec3 center, double radius, AABB box) {
        return distanceSquared(center, box) < radius * radius;
    }

    static boolean repel(Entity entity, Vec3 center, double radius, Predicate<Entity> stillMovable,
                         Predicate<AABB> avoidsOtherGardens) {
        Vec3 start = entity.position();
        AABB box = entity.getBoundingBox();
        Vec3 to = exit(entity, center, radius, avoidsOtherGardens);
        if (to.distanceToSqr(start) < MIN_MOVE * MIN_MOVE) return false;

        var permission = new Push(entity, to);
        if (NeoForge.EVENT_BUS.post(permission).isCanceled() || !entity.position().equals(start) || !stillMovable.test(entity)) return false;
        Vec3 requested = permission.getTarget().subtract(start);
        if (!Double.isFinite(requested.lengthSqr()) || requested.y != 0
                || requested.lengthSqr() > to.distanceToSqr(start) + 1.0E-7) return false;

        Vec3 accepted = SafeDodge.destination(entity, start, requested);
        Vec3 movement = accepted.subtract(start);
        AABB destination = entity.getBoundingBox().move(movement);
        if (movement.lengthSqr() < MIN_MOVE * MIN_MOVE || !avoidsOtherGardens.test(destination)
                || distanceSquared(center, destination) <= distanceSquared(center, box) + 1.0E-6) return false;

        if (entity instanceof ServerPlayer player) EvasiveEffects.moveInternally(player, accepted, true);
        else entity.teleportTo(accepted.x, accepted.y, accepted.z);
        Vec3 actual = entity.position().subtract(start);
        if (actual.horizontalDistanceSqr() < MIN_MOVE * MIN_MOVE) return false;
        if (entity instanceof Mob mob) mob.getNavigation().stop();
        Vec3 direction = new Vec3(actual.x, 0, actual.z).normalize();
        Vec3 velocity = entity.getDeltaMovement();
        entity.setDeltaMovement(velocity.add(direction.scale(Math.max(0, .32 - velocity.dot(direction)))));
        entity.hasImpulse = true;
        entity.hurtMarked = true;
        return !intersects(center, radius, entity.getBoundingBox());
    }

    private static Vec3 exit(Entity entity, Vec3 center, double radius, Predicate<AABB> avoidsOtherGardens) {
        Vec3 start = entity.position();
        AABB box = entity.getBoundingBox();
        Vec3 offset = box.getCenter().subtract(center);
        double yaw = offset.horizontalDistanceSqr() < 1.0E-7
                ? Math.toRadians(Math.floorMod(entity.getId() * 137, 360)) : Math.atan2(offset.z, offset.x);
        double gapY = axisGap(center.y, box.minY, box.maxY);
        double reach = Math.sqrt(Math.max(0, radius * radius - gapY * gapY));
        double best = distanceSquared(center, box);
        Vec3 fallback = start;
        for (int angle : ANGLES) {
            double a = yaw + Math.toRadians(angle);
            double x = Math.cos(a), z = Math.sin(a);
            double trailing = ((x >= 0 ? box.minX : box.maxX) - center.x) * x
                    + ((z >= 0 ? box.minZ : box.maxZ) - center.z) * z;
            double travel = reach + MARGIN - trailing;
            if (travel <= 0) continue;
            Vec3 next = SafeDodge.destination(entity, start, new Vec3(x * travel, 0, z * travel));
            AABB landed = box.move(next.subtract(start));
            double clearance = distanceSquared(center, landed);
            if (clearance <= best || !avoidsOtherGardens.test(landed)) continue;
            if (clearance >= radius * radius) return next;
            best = clearance;
            fallback = next;
        }
        return fallback;
    }

    private static double distanceSquared(Vec3 center, AABB box) {
        double x = axisGap(center.x, box.minX, box.maxX);
        double y = axisGap(center.y, box.minY, box.maxY);
        double z = axisGap(center.z, box.minZ, box.maxZ);
        return x * x + y * y + z * z;
    }

    private static double axisGap(double point, double min, double max) {
        return point - Math.clamp(point, min, max);
    }

    private GardenBoundary() {}
}
