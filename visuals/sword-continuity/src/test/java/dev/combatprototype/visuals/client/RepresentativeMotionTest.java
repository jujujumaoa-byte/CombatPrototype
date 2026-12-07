package dev.combatprototype.visuals.client;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

final class RepresentativeMotionTest {
    private static final RepresentativeMotion.Support NONE = RepresentativeMotion.Support.NONE;

    private static RepresentativeMotion.Support support(String action, double x, double z) {
        return RepresentativeMotion.support(action, true, false, false, 0, x, 0, z, x, z);
    }

    @Test void activePunchPoseIsImmediateAndContinuousInBothViews() {
        for (boolean firstPerson : new boolean[]{false, true}) {
            for (String action : new String[]{"ux03_punch_left", "ux03_punch_sprint", "ux03_punch_half", "ux03_punch_full"}) {
                float[] windup = RepresentativeMotion.sample(action, "windup", 1, "right_arm", false, firstPerson, NONE);
                float[] recovery = RepresentativeMotion.sample(action, "recovery", 0, "right_arm", false, firstPerson, NONE);
                assertArrayEquals(windup, recovery, .00001f);
                assertEquals(1, RepresentativeMotion.transitionWeight(action, "recovery", 0, 100_000_000));
            }
        }
    }

    @Test void sideSupportTracksPhysicalDirectionRatherThanHand() {
        var movingLeft = support("ux03_punch_left", .2, 0);
        var movingRight = support("ux03_punch_right", -.2, 0);
        float[] rightSupport = RepresentativeMotion.sample("ux03_punch_left", "windup", 1,
                "right_leg", false, false, movingLeft);
        float[] leftSupport = RepresentativeMotion.sample("ux03_punch_left", "windup", 1,
                "left_leg", false, false, movingLeft);
        assertTrue(Math.abs(leftSupport[0]) > Math.abs(rightSupport[0]));
        assertArrayEquals(rightSupport, RepresentativeMotion.sample("ux03_punch_left", "windup", 1,
                "right_leg", true, false, movingLeft), .00001f);
        assertTrue(Math.abs(RepresentativeMotion.sample("ux03_punch_right", "windup", 1,
                "right_leg", false, false, movingRight)[0]) > Math.abs(RepresentativeMotion.sample("ux03_punch_right",
                "windup", 1, "left_leg", false, false, movingRight)[0]));
    }

    @Test void measuredSupportConvergesForWallsAirborneKnockbackAndDirectionRelease() {
        final String action = "ux03_punch_forward";
        var moving = support(action, 0, .2);
        assertTrue(moving.forward() > 0);
        assertEquals(NONE, support(action, 0, 0));
        assertEquals(NONE, support(action, 0, -.2));
        assertEquals(NONE, RepresentativeMotion.support(action, true, true, false, 0, 0, 0, .2, 0, .2));
        assertEquals(NONE, RepresentativeMotion.support(action, false, false, false, 0, 0, 0, .2, 0, .2));
        assertEquals(NONE, RepresentativeMotion.support(action, true, false, true, 0, 0, 0, .2, 0, .2));
        assertEquals(NONE, RepresentativeMotion.support(action, true, false, false, 0, 0, 0, .2, 0, -.2));
        var stepUp = RepresentativeMotion.support(action, true, false, false, 0, 0, .45, .2, 0, .2);
        assertTrue(stepUp.forward() > 0 && stepUp.forward() < moving.forward());
        assertEquals(0, RepresentativeMotion.sample(action, "windup", 1, "body", false, false, NONE)[0]);
        assertNotEquals(0, RepresentativeMotion.sample(action, "windup", 1, "right_arm", false, false, NONE)[0]);
        assertTrue(RepresentativeMotion.sample(action, "windup", 1, "right_arm", false, true, moving)[5]
                < RepresentativeMotion.sample(action, "windup", 1, "right_arm", false, true, NONE)[5]);
    }

    @Test void shortenedStepUsesMeasuredDisplacementAndIgnoresDirectionWithoutMotion() {
        String action = "ux03_b_step_forward_left";
        var diagonal = support(action, .25, .25);
        assertTrue(diagonal.forward() > 0);
        assertTrue(diagonal.lateral() < 0);
        assertEquals(NONE, support(action, 0, 0));
        assertEquals(NONE, support(action, -.25, -.25));
        float shortStep = RepresentativeMotion.sample(action, "short_step", .2f, "left_leg", false, false, diagonal)[2];
        float fullStep = RepresentativeMotion.sample(action, "step", .2f, "left_leg", false, false, diagonal)[2];
        assertEquals(fullStep * .55f, shortStep, .00001f);
        assertArrayEquals(new float[6], RepresentativeMotion.sample(action, "step", .2f, "left_leg", false, false, NONE),
                .00001f);
    }

    @Test void swordActiveIsImmediateAndSweepAndAxeStayOnTheMainHand() {
        for (boolean firstPerson : new boolean[]{false, true}) {
            float[] end = RepresentativeMotion.sample("ux03_sword_sweep", "windup", 1, "right_arm", false, firstPerson, NONE);
            float[] start = RepresentativeMotion.sample("ux03_sword_sweep", "active", 0, "right_arm", false, firstPerson, NONE);
            assertArrayEquals(end, start, .00001f);
            assertEquals(1, RepresentativeMotion.transitionWeight("ux03_sword_sweep", "active", 0, 100_000_000));
            float[] mirror = RepresentativeMotion.sample("ux03_sword_sweep", "active", 0, "left_arm", true, firstPerson, NONE);
            assertEquals(start[0], mirror[0], .00001f);
            assertEquals(-start[1], mirror[1], .00001f);
            assertEquals(-start[2], mirror[2], .00001f);
            assertEquals(-start[3], mirror[3], .00001f);
            assertArrayEquals(new float[6], RepresentativeMotion.sample("ux03_sword_sweep", "active", .4f,
                    "right_arm", true, firstPerson, NONE));

            float[] axeRight = RepresentativeMotion.sample("ux03_axe_defense", "held", .4f, "right_arm", false, firstPerson, NONE);
            float[] axeLeft = RepresentativeMotion.sample("ux03_axe_defense", "held", .4f, "left_arm", true, firstPerson, NONE);
            assertEquals(axeRight[0], axeLeft[0], .00001f);
            assertEquals(-axeRight[2], axeLeft[2], .00001f);
            assertEquals(-axeRight[3], axeLeft[3], .00001f);
        }
    }

    @Test void heldChargeDistinctFromHalfAndFullRelease() {
        var loaded = RepresentativeMotion.sample("ux03_punch_charge", "charge", 1, "right_arm", false, false, NONE);
        var half = RepresentativeMotion.sample("ux03_punch_half", "recovery", 0, "right_arm", false, false, NONE);
        var full = RepresentativeMotion.sample("ux03_punch_full", "recovery", 0, "right_arm", false, false, NONE);
        assertTrue(loaded[0] > 0 && full[0] < half[0] && half[0] < 0);
        assertEquals(0, RepresentativeMotion.transitionWeight("ux03_punch_half", "windup", 0, 50_000_000));
        assertEquals(1, RepresentativeMotion.transitionWeight("ux03_punch_half", "windup", 50_000_000, 50_000_000));
    }

    @Test void angleBlendUsesShortestPath() {
        float from = (float) Math.toRadians(179), to = (float) Math.toRadians(-179);
        assertEquals(Math.PI, RepresentativeMotion.blendAngle(from, to, .5f, (float) Math.PI), .001);
    }
}
