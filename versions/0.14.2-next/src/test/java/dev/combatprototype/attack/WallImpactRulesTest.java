package dev.combatprototype.attack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WallImpactRulesTest {
    private static int ticks(double speed) {
        return WallImpactRules.stunTicks(speed, 0.6, 2.5, 60, 100);
    }

    @Test
    void belowThresholdAndInvalidSpeedsCannotStun() {
        assertEquals(0, ticks(0));
        assertEquals(0, ticks(-1));
        assertEquals(0, ticks(0.599999));
        assertEquals(0, ticks(Double.NaN));
        assertEquals(0, ticks(Double.POSITIVE_INFINITY));
        assertEquals(0, ticks(Double.NEGATIVE_INFINITY));
    }

    @Test
    void minimumAndMaximumContactSpeedsIncludeTheirBoundaries() {
        assertEquals(60, ticks(0.6));
        assertEquals(100, ticks(2.5));
        assertEquals(100, ticks(12));
    }

    @Test
    void anIntermediateRealImpactCanProduceFourSeconds() {
        assertEquals(80, ticks(1.55));
    }

    @Test
    void increasingImpactSpeedNeverShortensStunOrExceedsAcceptedBounds() {
        int previous = 60;
        for (int step = 0; step <= 100; step++) {
            int current = ticks(0.6 + (2.5 - 0.6) * step / 100.0);
            assertTrue(current >= previous, "Higher impact speed shortened stun at step " + step);
            assertTrue(current >= 60 && current <= 100, "Stun left the accepted 3–5 second range");
            previous = current;
        }
    }
}
