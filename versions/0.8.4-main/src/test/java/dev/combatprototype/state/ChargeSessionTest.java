package dev.combatprototype.state;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChargeSessionTest {
    @Test
    void punchThresholdIsInclusiveAtEightyTicks() {
        ChargeSession charge = new ChargeSession(1, ChargeKind.PUNCH, 100);
        assertFalse(charge.isFull(179, 80));
        assertTrue(charge.isFull(180, 80));
        assertTrue(charge.isFull(800, 80));
    }

    @Test
    void swordRemainsIncompleteUntilTwoHundredTicks() {
        ChargeSession charge = new ChargeSession(2, ChargeKind.SWORD, 250);
        assertFalse(charge.isFull(449, 200));
        assertTrue(charge.isFull(450, 200));
    }

    @Test
    void futureOrRewoundTicksNeverProduceNegativeCharge() {
        ChargeSession charge = new ChargeSession(3, ChargeKind.PUNCH, 100);
        assertEquals(0, charge.elapsed(99));
        assertEquals(0, charge.elapsed(100));
        assertEquals(1, charge.elapsed(101));
    }

    @Test
    void ExtremelyLongHoldsSaturateInsteadOfWrapping() {
        ChargeSession charge = new ChargeSession(4, ChargeKind.SWORD, 0);
        assertEquals(Integer.MAX_VALUE, charge.elapsed((long) Integer.MAX_VALUE + 1));
        assertEquals(Integer.MAX_VALUE, charge.elapsed(Long.MAX_VALUE));
        assertEquals(Integer.MAX_VALUE, new ChargeSession(5, ChargeKind.PUNCH, Long.MIN_VALUE).elapsed(Long.MAX_VALUE));
    }

    @Test
    void invalidSessionsAndThresholdsAreRejected() {
        assertThrows(NullPointerException.class, () -> new ChargeSession(1, null, 0));
        assertThrows(IllegalArgumentException.class, () -> new ChargeSession(1, ChargeKind.NONE, 0));
        assertThrows(IllegalArgumentException.class, () -> new ChargeSession(1, ChargeKind.PUNCH, 0).isFull(10, 0));
    }
}
