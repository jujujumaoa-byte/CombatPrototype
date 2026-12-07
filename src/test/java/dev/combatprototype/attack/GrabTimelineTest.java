package dev.combatprototype.attack;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GrabTimelineTest {
    @Test void threeHitsSpanTwoAndAHalfSecondsAndFollowTheirWindups() {
        var t = new GrabTimeline(14,18,6,8,3);
        assertEquals(8,t.windupAt(1)); assertEquals(14,t.hitAt(1));
        assertEquals(26,t.windupAt(2)); assertEquals(32,t.hitAt(2));
        assertEquals(44,t.windupAt(3)); assertEquals(50,t.hitAt(3)); assertEquals(50,t.durationTicks());
    }
    @Test void shortCustomLeadInCannotDamageBeforeTheSafePullAndWindupFinish() {
        var t = new GrabTimeline(0,2,8,8,3);
        assertEquals(2,t.windupTicks()); assertEquals(8,t.windupAt(1)); assertEquals(10,t.hitAt(1));
        assertEquals(14,t.durationTicks());
    }
    @Test void rejectsInvalidNodesAndUsesLongOffsetsForLargeSchedules() {
        assertThrows(IllegalArgumentException.class,()->new GrabTimeline(0,0,1,0,3));
        var t = new GrabTimeline(14,Integer.MAX_VALUE,6,8,16);
        assertEquals(14+15L*Integer.MAX_VALUE,t.hitAt(16));
        assertThrows(IllegalArgumentException.class,()->t.hitAt(0)); assertThrows(IllegalArgumentException.class,()->t.hitAt(17));
    }
}
