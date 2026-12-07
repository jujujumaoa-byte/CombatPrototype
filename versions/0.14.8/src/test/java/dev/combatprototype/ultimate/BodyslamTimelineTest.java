package dev.combatprototype.ultimate;

import dev.combatprototype.ultimate.BodyslamTimeline.Branch;
import dev.combatprototype.ultimate.BodyslamTimeline.Phase;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BodyslamTimelineTest {
    @Test void aPreservesBaselineAndBImplementsTheWorkOrder() {
        var a = BodyslamTimeline.A;
        var b = BodyslamTimeline.B;
        assertArrayEquals(new int[]{18, 28, 40, 48, 71, 70, 85, 113, 137, 153}, stages(a));
        assertArrayEquals(new int[]{10, 18, 29, 34, 48, 48, 60, 76, 90, 100}, stages(b));
        assertArrayEquals(new int[]{60, 100, 85, 167, 42}, control(a));
        assertArrayEquals(new int[]{40, 60, 58, 110, 28}, control(b));
        for (var timing : BodyslamTimeline.values()) for (var branch : new Branch[]{Branch.NORMAL, Branch.SUPER}) {
            int impact = timing.impact(branch);
            assertEquals(Phase.IMPACT, timing.phase(branch, impact));
            assertTrue(timing.locksMotion(branch, Phase.IMPACT));
            assertEquals(Phase.RECOVERY, timing.phase(branch, impact + 1));
            assertFalse(timing.locksMotion(branch, Phase.RECOVERY));
            assertEquals(Phase.END, timing.phase(branch, timing.end(branch)));
        }
        assertEquals(Phase.RECOVERY, b.phase(Branch.MISS, 27));
        assertTrue(b.locksMotion(Branch.MISS, Phase.RECOVERY));
        assertEquals(Phase.END, b.phase(Branch.MISS, 28));
    }

    private static int[] stages(BodyslamTimeline profile) {
        return new int[]{profile.approach, profile.grab, profile.head, profile.split, profile.normalImpact,
                profile.shoulderEnd, profile.tossEnd, profile.ascendEnd, profile.rotateEnd, profile.superImpact};
    }

    private static int[] control(BodyslamTimeline profile) {
        return new int[]{profile.stunned(Branch.NORMAL), profile.stunned(Branch.SUPER),
                profile.end(Branch.NORMAL), profile.end(Branch.SUPER), profile.end(Branch.MISS)};
    }
}
