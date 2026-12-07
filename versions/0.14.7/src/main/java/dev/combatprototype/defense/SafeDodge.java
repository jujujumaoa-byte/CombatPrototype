package dev.combatprototype.defense;

import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Continuous straight-line sweep of the player's actual box; no step-up, sliding, or chunk tickets. */
public final class SafeDodge {
    static final double CONTACT_GAP = 1.0E-5;
    private static final double EPSILON = 1.0E-9;

    public static Vec3 destination(ServerPlayer player, double distance) {
        if (!Double.isFinite(distance) || distance < 0) throw new IllegalArgumentException("Dodge distance must be finite and nonnegative");
        if (distance == 0) return player.position();
        double yaw = Math.toRadians(player.getYRot());
        // Minecraft yaw zero looks +Z; backwards is (sin(yaw), 0, -cos(yaw)). Pitch is irrelevant.
        Vec3 requested = new Vec3(Math.sin(yaw) * distance, 0, -Math.cos(yaw) * distance);
        return destination(player, player.position(), requested);
    }

    /** Reuses the same continuous collision sweep for an explicit horizontal movement, without moving the player. */
    public static Vec3 destination(ServerPlayer player, Vec3 from, Vec3 requested) {
        return destination((Entity)player, from, requested);
    }

    /** Same sweep for a grabbed living body's actual box; no teleport or chunk loading occurs here. */
    public static Vec3 destination(Entity player, Vec3 from, Vec3 requested) {
        return sweep(player, from, requested).destination();
    }

    /** Includes the unpadded obstruction fraction so a dash can distinguish a target from a nearer wall. */
    record Sweep(Vec3 destination, double limit) {}
    static Sweep sweep(Entity player, Vec3 from, Vec3 requested) {
        return sweep(player, from, requested, false, null);
    }

    public static Vec3 sweepSolid(ServerPlayer player,Vec3 from,Vec3 motion) {return sweep(player,from,motion,true,null).destination();}

    record MicroStep(Vec3 destination, LivingEntity crossed) {}

    static MicroStep micro(ServerPlayer player, Vec3 requested, double reach, double clearance,
                           Predicate<LivingEntity> canPass) {
        Vec3 from = player.position();
        Vec3 axis = requested.normalize();
        AABB box = player.getBoundingBox();
        Vec3 search = axis.scale(reach);
        Entity selected = null;
        LivingEntity target = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (Entity body : player.level().getEntities(player, box.expandTowards(search).inflate(EPSILON), SafeDodge::body)) {
            var resolved = ForcedHealthDamage.resolve(body);
            if (resolved == null || !CombatTargets.legal(player, body, resolved.core())) continue;
            double contact = collisionFraction(box, search, body.getBoundingBox());
            if (contact < nearest || Double.isFinite(contact) && contact == nearest && selected != null && body.getId() < selected.getId()) {
                selected = body;
                target = resolved.core();
                nearest = contact;
            }
        }
        // Choose the nearest body first. An unavailable pass leaves that body solid during the ordinary step.
        if (selected != null && canPass.test(target)) {
            double far = farEdge(selected.getBoundingBox(), axis);
            double past = far + farEdge(box, axis.scale(-1));
            // Put the player's position one block past the target support plane. If the player is
            // unusually wide, leave enough space to clear their trailing edge too.
            double wanted = Math.max(past + CONTACT_GAP, far - from.dot(axis) + clearance);
            if (wanted > 0) {
                var through = sweep(player, from, axis.scale(wanted), true, selected);
                if (through.destination().subtract(from).dot(axis) > past + EPSILON)
                    return new MicroStep(through.destination(), target);
            }
        }
        return new MicroStep(sweep(player, from, requested, true, null).destination(), null);
    }

    private static double farEdge(AABB box, Vec3 axis) {
        return (axis.x >= 0 ? box.maxX : box.minX) * axis.x + (axis.z >= 0 ? box.maxZ : box.minZ) * axis.z;
    }

    private static boolean body(Entity entity) {
        return entity.isAlive() && !entity.isRemoved() && !entity.isSpectator()
                && (entity instanceof LivingEntity || entity instanceof net.neoforged.neoforge.entity.PartEntity<?>);
    }

    private static Sweep sweep(Entity player, Vec3 from, Vec3 requested, boolean micro, Entity ignored) {
        double distance = requested.horizontalDistance();
        if (!Double.isFinite(from.x) || !Double.isFinite(from.y) || !Double.isFinite(from.z)
                || !Double.isFinite(distance) || !Double.isFinite(requested.y) || Math.abs(requested.y) > EPSILON) throw new IllegalArgumentException("Finite horizontal motion required");
        if (distance == 0) return new Sweep(from, 0);
        AABB box = player.getBoundingBox().move(from.subtract(player.position()));
        Level level = player.level();
        if (!loaded(level, box) || !clear(level, player, box, micro, ignored)) return new Sweep(from, 0);
        double fraction = loadedFraction(level, box, requested);
        fraction = Math.min(fraction, DomainSkills.gardenTravelFraction(player, from, requested));
        var border = level.getWorldBorder();
        if (requested.x > 0) fraction = Math.min(fraction, (border.getMaxX() - box.maxX) / requested.x);
        else if (requested.x < 0) fraction = Math.min(fraction, (border.getMinX() - box.minX) / requested.x);
        if (requested.z > 0) fraction = Math.min(fraction, (border.getMaxZ() - box.maxZ) / requested.z);
        else if (requested.z < 0) fraction = Math.min(fraction, (border.getMinZ() - box.minZ) / requested.z);
        fraction = Math.clamp(fraction, 0, 1);
        Vec3 bounded = requested.scale(fraction);
        AABB search = box.expandTowards(bounded).inflate(EPSILON);
        for (VoxelShape shape : level.getBlockCollisions(player, search))
            for (AABB obstacle : shape.toAabbs()) fraction = Math.min(fraction, collisionFraction(box, requested, obstacle));
        if (micro) {
            for (Entity other : level.getEntities(player, search, other -> obstructs(player, other, ignored)))
                fraction = Math.min(fraction, collisionFraction(box, requested, other.getBoundingBox()));
        } else {
            for (VoxelShape shape : level.getEntityCollisions(player, search))
                for (AABB obstacle : shape.toAabbs()) fraction = Math.min(fraction, collisionFraction(box, requested, obstacle));
        }
        double limit = fraction;
        if (fraction < 1) fraction = Math.max(0, fraction - CONTACT_GAP / distance);
        Vec3 movement = requested.scale(fraction);
        // Account for last-bit rounding or a custom collision provider before any teleport is sent.
        if (!clear(level, player, box.move(movement), micro, ignored)) {
            double low = 0, high = fraction;
            for (int i = 0; i < 30; i++) {
                double middle = (low + high) / 2;
                if (clear(level, player, box.move(requested.scale(middle)), micro, ignored)) low = middle; else high = middle;
            }
            movement = requested.scale(low);
            limit = low;
        }
        return new Sweep(from.add(movement), limit);
    }

    private static boolean obstructs(Entity player, Entity other, Entity ignored) {
        return other != ignored && !other.isSpectator() && (body(other) || player.canCollideWith(other));
    }

    private static boolean clear(Level level, Entity player, AABB box, boolean micro, Entity ignored) {
        if (!micro) return level.noCollision(player, box);
        return level.noBlockCollision(player, box)
                && level.getEntities(player, box, other -> obstructs(player, other, ignored)).isEmpty();
    }

    /** An additional actual body can obstruct a path even when it is a soft vanilla collider. */
    public static boolean crossesBody(ServerPlayer player, Vec3 from, Vec3 to, AABB body) {
        AABB box = player.getBoundingBox().move(from.subtract(player.position()));
        return box.intersects(body) || collisionFraction(box, to.subtract(from), body) < 1.0;
    }

    private static double loadedFraction(Level level, AABB box, Vec3 motion) {
        if (loaded(level, box.expandTowards(motion))) return 1;
        double low = 0, high = 1;
        for (int i = 0; i < 30; i++) {
            double middle = (low + high) / 2;
            if (loaded(level, box.expandTowards(motion.scale(middle)))) low = middle; else high = middle;
        }
        return low;
    }
    private static boolean loaded(Level level, AABB box) {
        int minX = (int)Math.floor(box.minX) >> 4, maxX = (int)Math.floor(box.maxX - EPSILON) >> 4;
        int minZ = (int)Math.floor(box.minZ) >> 4, maxZ = (int)Math.floor(box.maxZ - EPSILON) >> 4;
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++)
            if (!level.hasChunkAt(new BlockPos(x * 16, 0, z * 16))) return false;
        return true;
    }

    /** Earliest strict-overlap contact on a horizontal swept AABB, measured in requested-movement units. */
    static double collisionFraction(AABB box, Vec3 motion, AABB obstacle) {
        // Standing on a floor and sliding parallel to an existing side are not penetrating that shape.
        if (obstacle.maxY <= box.minY + EPSILON || obstacle.minY >= box.maxY - EPSILON) return Double.POSITIVE_INFINITY;
        double enter = Double.NEGATIVE_INFINITY, exit = Double.POSITIVE_INFINITY;
        double[] low = {box.minX, box.minZ}, high = {box.maxX, box.maxZ};
        double[] obstacleLow = {obstacle.minX, obstacle.minZ}, obstacleHigh = {obstacle.maxX, obstacle.maxZ};
        double[] delta = {motion.x, motion.z};
        for (int axis = 0; axis < 2; axis++) {
            if (Math.abs(delta[axis]) < EPSILON) {
                if (obstacleHigh[axis] <= low[axis] + EPSILON || obstacleLow[axis] >= high[axis] - EPSILON) return Double.POSITIVE_INFINITY;
                continue;
            }
            double a = (obstacleLow[axis] - high[axis]) / delta[axis];
            double b = (obstacleHigh[axis] - low[axis]) / delta[axis];
            enter = Math.max(enter, Math.min(a, b));
            exit = Math.min(exit, Math.max(a, b));
        }
        if (exit <= 0 || enter > exit || enter > 1) return Double.POSITIVE_INFINITY;
        return Math.max(0, enter);
    }
    private SafeDodge() {}
}
