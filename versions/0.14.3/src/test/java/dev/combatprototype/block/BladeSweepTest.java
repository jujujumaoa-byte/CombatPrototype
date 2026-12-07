package dev.combatprototype.block;

import dev.combatprototype.attack.SlashVolume.Bounds;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BladeSweepTest {
    private static Bounds point(double x, double y, double z) { return new Bounds(x, y, z, x, y, z); }
    private static BladeSweep sweep(double yaw0, double yaw1, double p0, double p1) {
        return new BladeSweep(0, 0, 0, yaw0, yaw1, p0, p1, 4, 7);
    }

    @Test void fixedDownwardBladeDoesNotClearEntityVolumeWidth() {
        assertTrue(sweep(0, 0, 0, 1).intersects(new Bounds(-0.1, 1, 3, 0.1, 2, 4)));
        assertFalse(sweep(0, 0, 0, 1).intersects(new Bounds(0.1, 1, 3, 1, 2, 4)));
        assertFalse(sweep(0, 0, 0, 1).intersects(point(0, 2, -0.1)));
    }

    @Test void partialProgressTouchesOnlyItsActualHeight() {
        assertTrue(sweep(0, 0, 0, 0.5).intersects(point(0, 3, 5)));
        assertFalse(sweep(0, 0, 0, 0.5).intersects(point(0, 1, 5)));
        assertTrue(sweep(0, 0, 0.5, 1).intersects(point(0, 0, 5)));
    }

    @Test void sameHeightRotationIncludesIntermediateAnglesWithoutSampling() {
        double angle = Math.toRadians(22.5);
        Bounds target = point(-6.5 * Math.sin(angle), 2, 6.5 * Math.cos(angle));
        assertFalse(sweep(0, 0, 0.5, 0.5).intersects(target));
        assertFalse(sweep(45, 45, 0.5, 0.5).intersects(target));
        assertTrue(sweep(0, 45, 0.5, 0.5).intersects(target));
    }

    @Test void descendingAndRotatingPreservesTimeCoupling() {
        double end = Math.toRadians(45);
        Bounds impossibleStart = point(-5 * Math.sin(end), 4, 5 * Math.cos(end));
        assertFalse(sweep(0, 45, 0, 1).intersects(impossibleStart));
        assertFalse(sweep(0, 45, 0, 1).intersects(point(0, 0, 5)));
        assertTrue(sweep(0, 45, 0, 1).intersects(point(-5 * Math.sin(end), 0, 5 * Math.cos(end))));
    }

    @Test void heightSlabsCannotBorrowYawFromAnotherTimeInEitherDirection() {
        Bounds bottomAtStartYaw = new Bounds(-0.01, 0, 5.99, 0.01, 1, 6.01);
        double c = 6 / Math.sqrt(2);
        Bounds topAtEndYaw = new Bounds(-c - 0.01, 3, c - 0.01, -c + 0.01, 4, c + 0.01);
        assertFalse(sweep(0, 45, 0, 1).intersects(bottomAtStartYaw));
        assertFalse(sweep(0, 45, 0, 1).intersects(topAtEndYaw));
        Bounds bottomAtReverseStart = new Bounds(-c - 0.01, 0, c - 0.01, -c + 0.01, 1, c + 0.01);
        Bounds topAtReverseEnd = new Bounds(-0.01, 3, 5.99, 0.01, 4, 6.01);
        assertFalse(sweep(45, 0, 0, 1).intersects(bottomAtReverseStart));
        assertFalse(sweep(45, 0, 0, 1).intersects(topAtReverseEnd));
    }

    @Test void forwardDepthIsRadialAndNotSectorBoundingSquare() {
        assertFalse(sweep(0, 45, 0.5, 0.5).intersects(point(-5.1, 2, 5.1)));
        assertTrue(sweep(0, 45, 0.5, 0.5).intersects(point(-4.8, 2, 4.8)));
        assertFalse(sweep(0, 0, 0, 1).intersects(point(0, 2, 7.01)));
    }

    @Test void crossingWrappedYawUsesShortArc() {
        assertTrue(sweep(179, -179, 0.5, 0.5).intersects(point(0, 2, -5)));
        assertFalse(sweep(179, -179, 0.5, 0.5).intersects(point(0, 2, 5)));
    }

    @Test void feetAnchorAndShapeHeightAreRespected() {
        BladeSweep translated = new BladeSweep(100.5, 64, -20, 0, 0, 0, 1, 4, 7);
        assertTrue(translated.intersects(new Bounds(100, 64, -18, 101, 65, -17)));
        assertFalse(translated.intersects(new Bounds(100, 63, -18, 101, 63.9, -17)));
        assertFalse(translated.intersects(new Bounds(100, 68.1, -18, 101, 69, -17)));
    }

    @Test void invalidNumbersAndBackwardsProgressAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> sweep(Double.NaN, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> sweep(0, 0, 0.6, 0.5));
        assertThrows(IllegalArgumentException.class, () -> sweep(0, 0, -0.1, 1));
    }
}
