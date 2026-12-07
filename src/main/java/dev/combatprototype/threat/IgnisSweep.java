package dev.combatprototype.threat;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

record IgnisSweep(Vec3 origin, AABB bossBox, float bodyYaw) implements ThreatEvent.Geometry {
    static final float REACH = 5.25F;
    static final float HEIGHT = 6;
    static final float ANGLE = 210;

    @Override
    public boolean intersects(AABB box) {
        return selects(box, false);
    }

    boolean nativeSelects(AABB box) {
        return selects(box, true);
    }

    private boolean selects(AABB box, boolean allowOutsidePlanarRangeOnWrap) {
        if (!bossBox.inflate(REACH, HEIGHT, REACH).intersects(box) || box.minY > origin.y + HEIGHT) return false;
        double dx = (box.minX + box.maxX) * .5 - origin.x;
        double dy = box.minY - origin.y;
        double dz = (box.minZ + box.maxZ) * .5 - origin.z;
        float width = (float) box.getXsize();
        if (Mth.sqrt((float) (dx * dx + dy * dy + dz * dz)) > REACH + width / 2) return false;
        float targetYaw = (float) ((Math.atan2(dz, dx) * (180 / Math.PI) - 90) % 360);
        float relativeYaw = positiveYaw(targetYaw) - positiveYaw(bodyYaw % 360);
        boolean wrapped = relativeYaw >= 360 - ANGLE / 2 || relativeYaw <= -360 + ANGLE / 2;
        if (allowOutsidePlanarRangeOnWrap && wrapped) return true;
        return (float) Math.sqrt(dx * dx + dz * dz) <= REACH
                && (wrapped || relativeYaw >= -ANGLE / 2 && relativeYaw <= ANGLE / 2);
    }

    private static float positiveYaw(float yaw) {
        return yaw < 0 ? yaw + 360 : yaw;
    }
}
