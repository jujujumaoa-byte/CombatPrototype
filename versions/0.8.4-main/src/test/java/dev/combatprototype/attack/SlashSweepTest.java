package dev.combatprototype.attack;

import dev.combatprototype.attack.SlashVolume.Bounds;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SlashSweepTest {
    private static Bounds tiny(double x, double y, double z) {
        return new Bounds(x - 0.000001, y - 0.000001, z - 0.000001,
                x + 0.000001, y + 0.000001, z + 0.000001);
    }

    private static Bounds onRay(double yaw, double depth) {
        double angle = Math.toRadians(yaw);
        return tiny(-Math.sin(angle) * depth, 2, Math.cos(angle) * depth);
    }

    @Test void findsInteriorRotationMissedByBothEndpointBoxes() {
        var start = SlashVolume.atFeet(0, 0, 0, 0);
        Bounds target = onRay(22.5, 6.5);
        assertFalse(start.intersects(target));
        assertFalse(SlashVolume.atFeet(0, 0, 0, 45).intersects(target));
        assertTrue(SlashSweep.intersects(start, 45, target));
    }

    @Test void reversingTheSameSegmentHasTheSameSweptRegion() {
        Bounds target = onRay(22.5, 6.5);
        assertTrue(SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, 45), 0, target));
        assertFalse(SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, 0), -45, target));
    }

    @Test void usesTheShortArcAcrossTheYawWrap() {
        Bounds target = onRay(180, 6.9);
        assertTrue(SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, 170), -170, target));
        assertFalse(SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, 170), -170, onRay(0, 6.9)));
    }

    @Test void rejectsBroadPhaseCornersAndTheRearHalfOfItsCylinder() {
        var start = SlashVolume.atFeet(0, 0, 0, 0);
        Bounds corner = tiny(4, 2, 4);
        assertTrue(SlashSweep.broadBounds(start).overlaps(corner));
        assertFalse(SlashSweep.intersects(start, 45, corner));
        assertFalse(SlashSweep.intersects(start, 45, onRay(180, 4)));
    }

    @Test void zeroRotationReducesToTheExistingStaticBox() {
        var start = SlashVolume.atFeet(0, 0, 0, 32);
        Bounds hit = onRay(32, 6.5), miss = onRay(77, 6.5);
        assertEquals(start.intersects(hit), SlashSweep.intersects(start, 392, hit));
        assertEquals(start.intersects(miss), SlashSweep.intersects(start, 32, miss));
    }

    @Test void heightRemainsAnchoredAtFeetForEveryInteriorAngle() {
        var start = SlashVolume.atFeet(12, 64, -5, 0);
        double x = 12 - Math.sin(Math.toRadians(22.5)) * 6.9;
        double z = -5 + Math.cos(Math.toRadians(22.5)) * 6.9;
        assertTrue(SlashSweep.intersects(start, 45, tiny(x, 66, z)));
        assertFalse(SlashSweep.intersects(start, 45, tiny(x, 63.9, z)));
        assertFalse(SlashSweep.intersects(start, 45, tiny(x, 68.1, z)));
    }

    @Test void partialIntersectionDoesNotRequireTheEntityCenterInside() {
        var start = SlashVolume.atFeet(0, 0, 0, 0);
        assertTrue(SlashSweep.intersects(start, 45, new Bounds(-7.5, 1, 5, -3, 3, 8)));
    }

    @Test void detectsAnExtremelyNarrowContactIntervalWithoutFixedAngularSampling() {
        // A far corner is on the maximum radius. Just inside it, the admissible angle
        // interval is much smaller than practical fixed-angle sampling increments.
        double angle = Math.toRadians(17.123456789), right = 1.5 - 1E-10, forward = 7 - 1E-10;
        double x = right * Math.cos(angle) - forward * Math.sin(angle);
        double z = right * Math.sin(angle) + forward * Math.cos(angle);
        Bounds point = new Bounds(x, 2, z, x, 2, z);
        assertTrue(SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, 0), 45, point));
    }

    @Test void exactFarCornerTangencyCountsAsContact() {
        double angle = Math.toRadians(17.123456789);
        double x = 1.5 * Math.cos(angle) - 7 * Math.sin(angle);
        double z = 1.5 * Math.sin(angle) + 7 * Math.cos(angle);
        assertTrue(SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, 0), 45,
                new Bounds(x, 2, z, x, 2, z)));
    }

    @Test void rootRoundingDoesNotLoseIsolatedCornerContactsAcrossTheWindow() {
        for (int i = 0; i <= 100; i++) {
            double yaw = 45.0 * i / 100, angle = Math.toRadians(yaw);
            double x = 1.5 * Math.cos(angle) - 7 * Math.sin(angle);
            double z = 1.5 * Math.sin(angle) + 7 * Math.cos(angle);
            assertTrue(SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, 0), 45,
                    new Bounds(x, 2, z, x, 2, z)), "Lost corner tangent at " + yaw);
        }
    }

    @Test void excludesAContactWithAnExplicitGapOutsideTheMaximumRadius() {
        double radius = Math.hypot(1.5, 7) + 0.0001;
        assertFalse(SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, 0), 45, onRay(20, radius)));
    }

    @Test void worldBorderCoordinatesAndConfigurableSizesKeepTheSameGeometry() {
        var start = new SlashVolume(29_999_980, 96, -29_999_980, 0, 6, 8, 14);
        double angle = Math.toRadians(22.5);
        assertTrue(SlashSweep.intersects(start, 45,
                tiny(29_999_980 - Math.sin(angle) * 13.5, 103,
                        -29_999_980 + Math.cos(angle) * 13.5)));
    }

    @Test void independentSegmentsDoNotSweepUnvisitedAnglesOnDirectionReversal() {
        Bounds unvisited = onRay(-22.5, 7);
        assertFalse(SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, 0), 30, unvisited));
        assertFalse(SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, 30), 15, unvisited));
    }

    @Test void deterministicDenseOracleNeverFindsASampledHitThatTheContinuousSolutionMisses() {
        Random random = new Random(0x534C415348L);
        for (int trial = 0; trial < 100; trial++) {
            double first = random.nextDouble() * 360 - 180;
            double delta = random.nextDouble() * 90 - 45;
            double x = random.nextDouble() * 16 - 8, z = random.nextDouble() * 16 - 8;
            double half = random.nextDouble() * 0.6 + 0.01;
            Bounds target = new Bounds(x - half, 1, z - half, x + half, 3, z + half);
            boolean denseHit = false;
            for (int step = 0; step <= 1000; step++) {
                if (SlashVolume.atFeet(0, 0, 0, first + delta * step / 1000).intersects(target)) {
                    denseHit = true;
                    break;
                }
            }
            boolean continuousHit = SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, first), first + delta, target);
            if (denseHit) assertTrue(continuousHit, "Missed sampled intersection in trial " + trial);
            // Broad randomized cases have generous margins. Exact corner/very narrow contact
            // cases are verified separately because dense sampling is not a proof of no hit.
            if (!continuousHit) assertFalse(denseHit);
        }
    }

    @Test void rejectsNonFiniteEndYawBeforeGeometryOrLibraryCalls() {
        var start = SlashVolume.atFeet(0, 0, 0, 0);
        assertThrows(IllegalArgumentException.class, () -> SlashSweep.intersects(start, Double.NaN, onRay(0, 3)));
        assertThrows(IllegalArgumentException.class, () -> SlashSweep.intersects(start, Double.POSITIVE_INFINITY, onRay(0, 3)));
    }

    @Test void subdivisionPreservesTheContinuousRegionAcrossWrappedDirections() {
        Random random = new Random(0x434F4E54414354L);
        for (int trial = 0; trial < 150; trial++) {
            double first = random.nextDouble() * 360 - 180;
            double delta = random.nextDouble() * 90 - 45;
            double x = random.nextDouble() * 16 - 8, z = random.nextDouble() * 16 - 8;
            Bounds target = new Bounds(x - 0.05, 1, z - 0.05, x + 0.05, 3, z + 0.05);
            boolean whole = SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, first), first + delta, target);
            boolean split = SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, first), first + delta / 2, target)
                    || SlashSweep.intersects(SlashVolume.atFeet(0, 0, 0, first + delta / 2), first + delta, target);
            assertEquals(whole, split, "Subdivision changed swept region in trial " + trial);
        }
    }
}
