package dev.combatprototype.defense;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.List;

/** Occupancy and continuous movement tests against the loaded world's actual collision shapes. */
final class BodyslamSpace {
    static Vec3 floor(Entity mover, Vec3 near) {
        var hit = mover.level().clip(new ClipContext(near.add(0, 0.2, 0), near.add(0, -3, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mover));
        return hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == net.minecraft.core.Direction.UP
                ? hit.getLocation().add(0, 0.001, 0) : null;
    }

    static boolean clear(Entity entity, AABB box) {
        return available(entity, box) && entity.level().noCollision(entity, box.deflate(1.0E-6));
    }

    static boolean canMove(Entity entity, AABB box, Vec3 motion) {
        AABB swept = box.expandTowards(motion);
        if (!available(entity, swept) || !clear(entity, box.move(motion))) return false;
        if (motion.lengthSqr() < 1.0E-10) return true;
        var accepted = Entity.collideBoundingBox(entity, motion, box.deflate(1.0E-6), entity.level(), List.of());
        return accepted.distanceToSqr(motion) < 1.0E-10;
    }

    private static boolean available(Entity entity, AABB box) {
        var level = entity.level();
        if (box.minY < level.getMinBuildHeight() || box.maxY >= level.getMaxBuildHeight()
                || box.minX < level.getWorldBorder().getMinX() || box.maxX >= level.getWorldBorder().getMaxX()
                || box.minZ < level.getWorldBorder().getMinZ() || box.maxZ >= level.getWorldBorder().getMaxZ()) return false;
        for (int x = ((int)Math.floor(box.minX)) >> 4; x <= ((int)Math.floor(box.maxX)) >> 4; x++)
            for (int z = ((int)Math.floor(box.minZ)) >> 4; z <= ((int)Math.floor(box.maxZ)) >> 4; z++)
                if (!level.hasChunkAt(new BlockPos(x * 16, 0, z * 16))) return false;
        return true;
    }
    private BodyslamSpace() {}
}
