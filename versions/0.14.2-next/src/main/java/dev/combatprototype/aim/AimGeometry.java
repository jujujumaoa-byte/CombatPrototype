package dev.combatprototype.aim;

import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** World queries shared by the crosshair, lock-on preview and authoritative attack inputs. */
public final class AimGeometry {
    public static final double SIGHT_DISTANCE = 40;
    public static final double SEARCH_COSINE = Math.cos(Math.toRadians(25));
    public static final double MAX_CAMERA_OFFSET = 12;

    public record View(float yaw, float pitch, float dx, float dy, float dz) {
        public static View from(Vec3 look, Vec3 offset) {
            return new View(AimGeometry.yaw(look), AimGeometry.pitch(look), (float) offset.x, (float) offset.y, (float) offset.z);
        }
        public Vec3 look() { return Vec3.directionFromRotation(pitch, yaw); }
        public Vec3 offset() { return new Vec3(dx, dy, dz); }
        public boolean valid() {
            return Float.isFinite(yaw) && Math.abs(yaw) <= 180 && Float.isFinite(pitch) && Math.abs(pitch) <= 90
                    && offset().lengthSqr() <= MAX_CAMERA_OFFSET * MAX_CAMERA_OFFSET;
        }
    }

    public static float yaw(Vec3 direction) {
        return Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-direction.x, direction.z)));
    }

    public static float pitch(Vec3 direction) {
        return (float) Math.toDegrees(Math.atan2(-direction.y, direction.horizontalDistance()));
    }

    public static double nearestDistanceSquared(Vec3 from, AABB box) {
        return from.distanceToSqr(new Vec3(Math.clamp(from.x, box.minX, box.maxX), Math.clamp(from.y, box.minY, box.maxY),
                Math.clamp(from.z, box.minZ, box.maxZ)));
    }

    public static boolean withinCone(Vec3 from, Vec3 look, Vec3 point, double minimumCosine) {
        Vec3 delta = point.subtract(from);
        return delta.lengthSqr() < 1.0E-8 || delta.dot(look) >= minimumCosine * delta.length();
    }

    public static CombatTargets.Target candidate(Player player, Entity struck) {
        if (struck == null || struck.isPassengerOfSameVehicle(player)) return null;
        var body = ForcedHealthDamage.resolve(struck);
        if (body == null || body.core() instanceof ArmorStand || body.core().isInvisibleTo(player) || body.core().hasEffect(MobEffects.INVISIBILITY)
                || body.core() instanceof Player other && other.getAbilities().invulnerable
                || !CombatTargets.legalPreview(player, struck, body.core())) return null;
        return new CombatTargets.Target(struck, body.core());
    }

    /** True if the viewport point is reachable from this physical origin through loaded blocks. */
    public static boolean visible(Player player, Vec3 from, Vec3 to) {
        if (!loaded(player, from, to)) return false;
        var hit = player.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(to) <= 1.0E-8;
    }

    private static boolean loaded(Player player, Vec3 from, Vec3 to) {
        int minX = Mth.floor(Math.min(from.x, to.x)) >> 4, maxX = Mth.floor(Math.max(from.x, to.x)) >> 4;
        int minZ = Mth.floor(Math.min(from.z, to.z)) >> 4, maxZ = Mth.floor(Math.max(from.z, to.z)) >> 4;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!player.level().hasChunkAt(new BlockPos(x << 4, 0, z << 4))) return false;
            }
        }
        return true;
    }

    public static Vec3 cameraOrigin(Player player, View view) {
        Vec3 eye = player.getEyePosition(), offset = view.offset(), camera = eye.add(offset);
        // A detached view should still face roughly toward its subject. Allow shoulder offsets and eye interpolation.
        if (offset.lengthSqr() > 2.25 && view.look().dot(offset) > offset.length() * .18) return null;
        if (!player.level().getWorldBorder().isWithinBounds(BlockPos.containing(camera)) || !visible(player, eye, camera)) return null;
        return camera;
    }

    public record Point(Vec3 position, Entity entity) {}

    public static Point crosshair(Player player, Vec3 camera, Vec3 look) {
        Vec3 end = camera.add(look.scale(SIGHT_DISTANCE));
        if (!loaded(player, camera, end)) {
            end = camera.add(look.scale(16));
            if (!loaded(player, camera, end)) return new Point(end, null);
        }
        var block = player.level().clip(new ClipContext(camera, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (block.getType() != HitResult.Type.MISS) end = block.getLocation();
        double nearest = camera.distanceToSqr(end);
        Vec3 point = end;
        Entity target = null;
        for (var entity : player.level().getEntities(player, new AABB(camera, end).inflate(1))) {
            if (!entity.isAlive() || !entity.isPickable() || entity.isSpectator() || entity.isInvisibleTo(player)
                    || entity.isPassengerOfSameVehicle(player)) continue;
            AABB box = entity.getBoundingBox();
            Vec3 hit = box.contains(camera) ? camera : box.clip(camera, end).orElse(null);
            if (hit == null) continue;
            double distance = camera.distanceToSqr(hit);
            if (distance > nearest || distance == nearest && (target == null || entity.getId() >= target.getId())) continue;
            // A point just inside an exposed hitbox avoids missing its near face on the second ray.
            Vec3 inset = hit.add(look.scale(.025));
            point = box.contains(inset) && camera.distanceToSqr(inset) < camera.distanceToSqr(end) ? inset : hit;
            nearest = distance;
            target = entity;
        }
        return new Point(point, target);
    }

    /** Candidate points cover visible upper/middle/lower slices and the exact reticle hit on large targets. */
    public static List<Vec3> points(AABB box, Vec3 camera, Vec3 look) {
        List<Vec3> points = new ArrayList<>(16);
        box.clip(camera, camera.add(look.scale(64))).ifPresent(hit -> points.add(hit.lerp(box.getCenter(), .015)));
        for (double height : new double[]{.62, .86, .26}) {
            double y = Mth.lerp(height, box.minY, box.maxY);
            double x = (box.minX + box.maxX) * .5, z = (box.minZ + box.maxZ) * .5;
            points.add(new Vec3(x, y, z));
            points.add(new Vec3(Mth.lerp(.12, box.minX, box.maxX), y, z));
            points.add(new Vec3(Mth.lerp(.88, box.minX, box.maxX), y, z));
            points.add(new Vec3(x, y, Mth.lerp(.12, box.minZ, box.maxZ)));
            points.add(new Vec3(x, y, Mth.lerp(.88, box.minZ, box.maxZ)));
        }
        return points;
    }

    public static Vec3 visiblePoint(Player player, AABB box, Vec3 camera, Vec3 look, double cone) {
        Vec3 eye = player.getEyePosition(), best = null;
        boolean fromEye = eye.equals(camera);
        double bestAngle = cone;
        for (Vec3 point : points(box, camera, look)) {
            Vec3 delta = point.subtract(camera);
            double cosine = delta.lengthSqr() < 1.0E-8 ? 1 : delta.normalize().dot(look);
            if (cosine >= bestAngle && visible(player, camera, point) && (fromEye || visible(player, eye, point))) {
                bestAngle = cosine;
                best = point;
            }
        }
        return best;
    }

    private AimGeometry() {}
}
