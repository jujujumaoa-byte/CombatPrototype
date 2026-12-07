package dev.combatprototype.defense;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Sweeps the locked body's entire box against the inside of the closed sphere. */
public record GardenShell(Vec3 center, double radius) {
    public boolean contains(AABB body) {
        return farthestSquared(body, 0, 0, 0) <= radius * radius + 1.0E-6;
    }

    private double farthestSquared(AABB box, double dx, double dy, double dz) {
        double x = Math.max(Math.abs(box.minX - center.x + dx), Math.abs(box.maxX - center.x + dx));
        double y = Math.max(Math.abs(box.minY - center.y + dy), Math.abs(box.maxY - center.y + dy));
        double z = Math.max(Math.abs(box.minZ - center.z + dz), Math.abs(box.maxZ - center.z + dz));
        return x*x + y*y + z*z;
    }

    public double travelFraction(AABB box, Vec3 motion) {
        // Resizing in place or an independently allowed teleport must not snap the entity back.
        return travelFraction(box, motion, Math.max(radius * radius, farthestSquared(box, 0, 0, 0)));
    }

    private double travelFraction(AABB box, Vec3 motion, double limit) {
        if (farthestSquared(box, motion.x, motion.y, motion.z) <= limit) return 1;
        // The allowed set is convex. With a legal start, there is a single exit on this segment.
        double lo = 0, hi = 1;
        for (int i = 0; i < 40; i++) {
            double t = (lo + hi) * .5;
            if (farthestSquared(box, motion.x*t, motion.y*t, motion.z*t) <= limit) lo = t;
            else hi = t;
        }
        return lo;
    }

    public Vec3 slide(AABB box, Vec3 motion) {
        double hit = travelFraction(box, motion);
        if (hit == 1) return motion;
        Vec3 contact = motion.scale(hit);
        if (motion.horizontalDistanceSqr() < 1e-14) return contact;

        // Keep the elevation reached before contact. Fit the requested horizontal endpoint
        // into this slice of the sphere, so walking around the wall cannot lift or sink feet.
        Vec3 middle = box.getCenter();
        Vec3 axis = new Vec3(center.x - middle.x, contact.y, center.z - middle.z);
        Vec3 outward = new Vec3(motion.x - axis.x, 0, motion.z - axis.z);
        double limit = Math.max(radius * radius, farthestSquared(box, 0, 0, 0));
        Vec3 result = axis.add(outward.scale(travelFraction(box.move(axis), outward, limit)));
        // A body that changed size or started outside can always move back toward the shell.
        double safe = travelFraction(box, result);
        return safe == 1 ? result : result.scale(safe);
    }
}
