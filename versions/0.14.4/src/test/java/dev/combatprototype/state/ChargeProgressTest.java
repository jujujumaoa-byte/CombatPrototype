package dev.combatprototype.state;

import dev.combatprototype.attack.BlackFlashWindow;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChargeProgressTest {
    @Test void fiftyFiveProgressCrossesIntoExactlyFiveRealTicks() {
        var charge = new ChargeProgress(60, 100);
        assertEquals(55, charge.advance(155));
        assertTrue(charge.adjustOnHit(155, 10));
        assertEquals(60, charge.advance(155));
        assertEquals(155, charge.fullAt());
        assertFalse(BlackFlashWindow.contains(charge.fullAt(), 154, 5));
        for (long t = 155; t < 160; t++) {
            assertFalse(charge.adjustOnHit(t, 10));
            assertTrue(BlackFlashWindow.contains(charge.fullAt(), t, 5));
        }
        assertFalse(BlackFlashWindow.contains(charge.fullAt(), 160, 5));
    }

    @Test void fiftyTickPresetCanBeReachedByAccelerationOrOrdinaryTime() {
        var early = new ChargeProgress(50, 100);
        early.adjustOnHit(144, 10);
        assertEquals(144, early.fullAt());
        var natural = new ChargeProgress(50, 100);
        assertEquals(50, natural.advance(154));
        assertEquals(150, natural.fullAt());
    }

    @Test void swordSetbacksAndHoldUseDifferentClocks() {
        var charge = new ChargeProgress(120, 10);
        assertTrue(charge.adjustOnHit(110, -40));
        assertEquals(60, charge.advance(110));
        assertTrue(charge.adjustOnHit(110, -40));
        assertEquals(20, charge.advance(110));
        assertTrue(charge.adjustOnHit(110, -40));
        assertEquals(0, charge.advance(110));
        assertEquals(119, charge.advance(229));
        assertFalse(charge.holdExpired(229, 60));
        assertEquals(120, charge.advance(230));
        assertFalse(charge.adjustOnHit(231, -40));
        assertEquals(230, charge.fullAt());
        assertFalse(charge.holdExpired(289, 60));
        assertTrue(charge.holdExpired(290, 60));
    }
}
