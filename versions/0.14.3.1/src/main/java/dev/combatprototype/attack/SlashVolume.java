package dev.combatprototype.attack;

import org.joml.Intersectiond;
import org.joml.Vector3d;

/**
 * Static horizontal sword volume, anchored at the player's feet. Pitch never rotates its height.
 * SlashSweep adds continuous rotation; the independent BladeSweep controls block destruction.
 * Uses Minecraft's existing JOML 1.10.5 public OBB collision API; no copied SAT implementation.
 */
public record SlashVolume(double feetX, double feetY, double feetZ, double yawDegrees,
                          double width, double height, double depth) {
    public SlashVolume {
        requireFinite(feetX, feetY, feetZ, yawDegrees, width, height, depth);
        if (width <= 0 || height <= 0 || depth <= 0) throw new IllegalArgumentException("Volume dimensions must be positive");
        yawDegrees = Math.IEEEremainder(yawDegrees, 360.0);
    }

    public static SlashVolume atFeet(double x, double y, double z, double yawDegrees) {
        return new SlashVolume(x, y, z, yawDegrees, 3.0, 4.0, 7.0);
    }

    /** Pure world-axis box; edge contact is included, matching the collision library's semantics. */
    public record Bounds(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        public Bounds {
            requireFinite(minX, minY, minZ, maxX, maxY, maxZ);
            if (minX > maxX || minY > maxY || minZ > maxZ) throw new IllegalArgumentException("Inverted bounds");
        }
        public boolean overlaps(Bounds other) {
            return Intersectiond.testAabAab(minX, minY, minZ, maxX, maxY, maxZ,
                    other.minX, other.minY, other.minZ, other.maxX, other.maxY, other.maxZ);
        }
    }

    /** Broad phase only: a rotated box does not fill all corners of its world-axis bounds. */
    public Bounds bounds() {
        double angle = Math.toRadians(yawDegrees);
        double sin = Math.sin(angle), cos = Math.cos(angle);
        double centerX = feetX - sin * depth / 2, centerZ = feetZ + cos * depth / 2;
        double halfX = Math.abs(cos) * width / 2 + Math.abs(sin) * depth / 2;
        double halfZ = Math.abs(sin) * width / 2 + Math.abs(cos) * depth / 2;
        return new Bounds(centerX - halfX, feetY, centerZ - halfZ, centerX + halfX, feetY + height, centerZ + halfZ);
    }

    /** Final OBB-vs-AABB check. World/block visibility is deliberately outside entity geometry. */
    public boolean intersects(Bounds target) {
        if (!bounds().overlaps(target)) return false;
        double angle = Math.toRadians(yawDegrees);
        double sin = Math.sin(angle), cos = Math.cos(angle);
        return Intersectiond.testObOb(
                new Vector3d(feetX - sin * depth / 2, feetY + height / 2, feetZ + cos * depth / 2),
                new Vector3d(cos, 0, sin), new Vector3d(0, 1, 0), new Vector3d(-sin, 0, cos),
                new Vector3d(width / 2, height / 2, depth / 2),
                new Vector3d(target.minX / 2 + target.maxX / 2, target.minY / 2 + target.maxY / 2, target.minZ / 2 + target.maxZ / 2),
                new Vector3d(1, 0, 0), new Vector3d(0, 1, 0), new Vector3d(0, 0, 1),
                new Vector3d((target.maxX - target.minX) / 2, (target.maxY - target.minY) / 2, (target.maxZ - target.minZ) / 2));
    }

    private static void requireFinite(double... values) {
        for (double value : values) if (!Double.isFinite(value)) throw new IllegalArgumentException("Geometry must be finite");
    }
}
