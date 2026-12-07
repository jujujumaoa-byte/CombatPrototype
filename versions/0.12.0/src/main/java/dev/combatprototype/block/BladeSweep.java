package dev.combatprototype.block;

import dev.combatprototype.attack.SlashVolume.Bounds;

/**
 * Prototype blade: a radial edge from the feet's horizontal position to seven blocks forward,
 * descending from feet+height to feet over the slash. Its continuous ruled surface has no width;
 * it does not fill the three-block-wide entity damage volume. Pitch has no effect.
 */
public record BladeSweep(double feetX, double feetY, double feetZ, double fromYaw, double toYaw,
                         double progressFrom, double progressTo, double height, double depth) {
    private static final double EPS = 1e-9;

    public BladeSweep {
        for (double value : new double[]{feetX, feetY, feetZ, fromYaw, toYaw, progressFrom, progressTo, height, depth}) {
            if (!Double.isFinite(value)) throw new IllegalArgumentException("Blade coordinates must be finite");
        }
        if (height <= 0 || depth <= 0 || progressFrom < 0 || progressTo > 1 || progressFrom > progressTo) {
            throw new IllegalArgumentException("Invalid blade dimensions or progress");
        }
        fromYaw = Math.IEEEremainder(fromYaw, 360);
        toYaw = fromYaw + Math.IEEEremainder(Math.IEEEremainder(toYaw, 360) - fromYaw, 360);
    }

    public boolean intersects(Bounds box) {
        double y0 = feetY + height * (1 - progressFrom);
        double dy = -height * (progressTo - progressFrom);
        double low = 0, high = 1;
        if (Math.abs(dy) < EPS) {
            if (y0 < box.minY() - EPS || y0 > box.maxY() + EPS) return false;
        } else {
            low = Math.max(low, (box.maxY() - y0) / dy);
            high = Math.min(high, (box.minY() - y0) / dy);
            if (low > high + EPS) return false;
        }
        double a = Math.toRadians(fromYaw + (toYaw - fromYaw) * low);
        double b = Math.toRadians(fromYaw + (toYaw - fromYaw) * high);
        double minX = box.minX() - feetX, maxX = box.maxX() - feetX;
        double minZ = box.minZ() - feetZ, maxZ = box.maxZ() - feetZ;
        if (minX <= 0 && maxX >= 0 && minZ <= 0 && maxZ >= 0) return true;
        if (rayIntersects(a, minX, minZ, maxX, maxZ) || rayIntersects(b, minX, minZ, maxX, maxZ)) return true;
        for (double x : new double[]{minX, maxX}) {
            for (double z : new double[]{minZ, maxZ}) {
                if (x * x + z * z <= depth * depth + EPS && withinAngle(x, z, a, b)) return true;
            }
            if (Math.abs(x) <= depth) {
                double z = Math.sqrt(Math.max(0, depth * depth - x * x));
                if (z >= minZ - EPS && z <= maxZ + EPS && withinAngle(x, z, a, b)) return true;
                if (-z >= minZ - EPS && -z <= maxZ + EPS && withinAngle(x, -z, a, b)) return true;
            }
        }
        for (double z : new double[]{minZ, maxZ}) {
            if (Math.abs(z) <= depth) {
                double x = Math.sqrt(Math.max(0, depth * depth - z * z));
                if (x >= minX - EPS && x <= maxX + EPS && withinAngle(x, z, a, b)) return true;
                if (-x >= minX - EPS && -x <= maxX + EPS && withinAngle(-x, z, a, b)) return true;
            }
        }
        return false;
    }

    private boolean rayIntersects(double angle, double minX, double minZ, double maxX, double maxZ) {
        double low = 0, high = depth;
        double[] directions = {-Math.sin(angle), Math.cos(angle)};
        double[] minima = {minX, minZ}, maxima = {maxX, maxZ};
        for (int axis = 0; axis < 2; axis++) {
            double direction = directions[axis];
            if (Math.abs(direction) < EPS) {
                if (minima[axis] > EPS || maxima[axis] < -EPS) return false;
            } else {
                double t0 = minima[axis] / direction, t1 = maxima[axis] / direction;
                low = Math.max(low, Math.min(t0, t1));
                high = Math.min(high, Math.max(t0, t1));
                if (low > high + EPS) return false;
            }
        }
        return true;
    }

    private static boolean withinAngle(double x, double z, double from, double to) {
        double angle = Math.atan2(-x, z);
        double center = (from + to) / 2;
        double relative = Math.IEEEremainder(angle - center, Math.PI * 2);
        return Math.abs(relative) <= Math.abs(to - from) / 2 + EPS;
    }
}
