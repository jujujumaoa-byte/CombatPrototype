package dev.combatprototype.ultimate;

import dev.combatprototype.ultimate.BodyslamTimeline.Branch;
import dev.combatprototype.ultimate.BodyslamTimeline.Phase;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BodyslamTimelineTest {
    @Test void preservesBothReleasedTimelines() {
        var a = BodyslamTimeline.A;
        var b = BodyslamTimeline.B;
        assertArrayEquals(new int[]{18, 28, 40, 48, 71, 70, 85, 113, 137, 153}, stages(a));
        assertArrayEquals(new int[]{7, 16, 23, 30, 30, 47, 53, 87, 94, 115}, stages(b));
        assertArrayEquals(new int[]{60, 100, 85, 167, 42}, control(a));
        assertArrayEquals(new int[]{40, 60, 48, 162, 26}, control(b));
        for (var timing : BodyslamTimeline.values()) for (var branch : new Branch[]{Branch.NORMAL, Branch.SUPER}) {
            int impact = timing.impact(branch);
            assertEquals(Phase.IMPACT, timing.phase(branch, impact));
            assertTrue(timing.locksMotion(branch, Phase.IMPACT));
            assertEquals(Phase.RECOVERY, timing.phase(branch, impact + 1));
            assertFalse(timing.locksMotion(branch, Phase.RECOVERY));
            assertEquals(Phase.END, timing.phase(branch, timing.end(branch)));
        }
        assertEquals(Phase.RECOVERY, b.phase(Branch.MISS, 25));
        assertTrue(b.locksMotion(Branch.MISS, Phase.RECOVERY));
        assertEquals(Phase.END, b.phase(Branch.MISS, 26));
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
