package dev.combatprototype.attack;

import dev.combatprototype.attack.SlashVolume.Bounds;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.joml.Intersectiond;

/**
 * Continuous horizontal rotation of a feet-anchored rectangle, with constant vertical extent.
 * The supplied yaw samples must be consecutive accepted samples (the shortest arc is used).
 * Translation is not interpolated: the caller supplies the feet position for this segment.
 *
 * Rather than sampling a fixed number of orientations, enumerate every vertex/edge contact
 * angle of the two horizontal rectangles. Between consecutive contacts the intersection state
 * cannot change. JOML performs the final static intersection at contacts and interval midpoints.
 */
public final class SlashSweep {
    private static final double FULL_TURN = Math.PI * 2;

    /** Full-radius broad phase only. In particular, its rear half is not an attack region. */
    public static Bounds broadBounds(SlashVolume start) {
        Objects.requireNonNull(start, "start");
        double radius = Math.nextUp(Math.hypot(start.width() / 2, start.depth()));
        return new Bounds(Math.nextDown(start.feetX() - radius), Math.nextDown(start.feetY()),
                Math.nextDown(start.feetZ() - radius), Math.nextUp(start.feetX() + radius),
                Math.nextUp(start.feetY() + start.height()), Math.nextUp(start.feetZ() + radius));
    }

    /**
     * Does any orientation on the shortest signed arc from start.yaw to endYaw hit target?
     * Pitch never changes this volume. No block visibility/occlusion checks are performed.
     * Contact counts as a hit, using JOML's SAT tolerance plus 32 coordinate ULPs to
     * cover trigonometric/root rounding at an isolated zero-area contact.
     */
    public static boolean intersects(SlashVolume start, double endYaw, Bounds target) {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(target, "target");
        if (!Double.isFinite(endYaw)) throw new IllegalArgumentException("End yaw must be finite");
        if (!broadBounds(start).overlaps(target)) return false;

        // Work near the origin to avoid throwing away contact precision near the world border.
        Bounds relative = new Bounds(target.minX() - start.feetX(), target.minY() - start.feetY(),
                target.minZ() - start.feetZ(), target.maxX() - start.feetX(),
                target.maxY() - start.feetY(), target.maxZ() - start.feetZ());
        double first = Math.toRadians(start.yawDegrees());
        double delta = Math.toRadians(Math.IEEEremainder(
                Math.IEEEremainder(endYaw, 360) - start.yawDegrees(), 360));
        double last = first + delta;
        double low = Math.min(first, last), high = Math.max(first, last);
        if (hits(start, relative, first) || hits(start, relative, last)) return true;
        if (delta == 0) return false;

        List<Double> contacts = new ArrayList<>(66);
        contacts.add(low);
        contacts.add(high);
        double halfWidth = start.width() / 2;
        double[] xs = {relative.minX(), relative.maxX()};
        double[] zs = {relative.minZ(), relative.maxZ()};

        // A moving vertex (r,f) has x=r*cos(a)-f*sin(a), z=r*sin(a)+f*cos(a).
        // Each crossing of either infinite AABB edge line is a possible contact.
        for (double right : new double[]{-halfWidth, halfWidth}) {
            for (double forward : new double[]{0, start.depth()}) {
                for (double x : xs) roots(contacts, right, -forward, x, low, high);
                for (double z : zs) roots(contacts, forward, right, z, low, high);
            }
        }
        // Conversely an AABB vertex touches a moving side when its projection on R/F
        // reaches +/-halfWidth or 0/depth. Both kinds are needed for partial overlap.
        for (double x : xs) {
            for (double z : zs) {
                roots(contacts, x, z, -halfWidth, low, high);
                roots(contacts, x, z, halfWidth, low, high);
                roots(contacts, z, -x, 0, low, high);
                roots(contacts, z, -x, start.depth(), low, high);
            }
        }
        Collections.sort(contacts);
        double previous = contacts.getFirst();
        for (double contact : contacts) {
            if (hits(start, relative, contact)) return true;
            if (contact > previous && hits(start, relative, previous + (contact - previous) / 2)) return true;
            previous = contact;
        }
        return false;
    }

    private static boolean hits(SlashVolume start, Bounds relative, double radians) {
        double sin = Math.sin(radians), cos = Math.cos(radians);
        // Do not repeat SlashVolume's exact world-AABB broad phase at a computed contact
        // angle: one last-bit trigonometric rounding can reject a true zero-area tangent
        // before the library's deliberately tolerant SAT check ever runs.
        double scale = Math.max(1, Math.max(Math.max(start.width(), start.height()), start.depth()));
        scale = Math.max(scale, Math.max(Math.abs(relative.minX()), Math.abs(relative.maxX())));
        scale = Math.max(scale, Math.max(Math.abs(relative.minY()), Math.abs(relative.maxY())));
        scale = Math.max(scale, Math.max(Math.abs(relative.minZ()), Math.abs(relative.maxZ())));
        double rounding = 32 * Math.ulp(scale);
        return Intersectiond.testObOb(
                -sin * start.depth() / 2, start.height() / 2, cos * start.depth() / 2,
                cos, 0, sin, 0, 1, 0, -sin, 0, cos,
                start.width() / 2, start.height() / 2, start.depth() / 2,
                relative.minX() / 2 + relative.maxX() / 2,
                relative.minY() / 2 + relative.maxY() / 2,
                relative.minZ() / 2 + relative.maxZ() / 2,
                1, 0, 0, 0, 1, 0, 0, 0, 1,
                (relative.maxX() - relative.minX()) / 2 + rounding,
                (relative.maxY() - relative.minY()) / 2 + rounding,
                (relative.maxZ() - relative.minZ()) / 2 + rounding);
    }

    /** All solutions of a*cos(theta)+b*sin(theta)=c in the closed angle interval. */
    private static void roots(List<Double> result, double a, double b, double c, double low, double high) {
        double radius = Math.hypot(a, b);
        if (radius == 0) return;
        if (Math.abs(c) > radius && Math.abs(c) - radius > 8 * Math.ulp(Math.max(Math.abs(c), radius))) return;
        double phase = Math.atan2(b, a);
        // Clamp the ratio to protect acos against last-bit rounding at a tangent.
        double offset = Math.acos(Math.clamp(c / radius, -1.0, 1.0));
        periodicRoot(result, phase - offset, low, high);
        periodicRoot(result, phase + offset, low, high);
    }

    private static void periodicRoot(List<Double> result, double root, double low, double high) {
        long firstTurn = (long) Math.ceil((low - root) / FULL_TURN);
        long lastTurn = (long) Math.floor((high - root) / FULL_TURN);
        for (long turn = firstTurn; turn <= lastTurn; turn++) {
            double candidate = root + turn * FULL_TURN;
            if (candidate >= low && candidate <= high) result.add(candidate);
        }
    }

    private SlashSweep() {}
}
