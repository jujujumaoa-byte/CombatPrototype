package dev.combatprototype.input;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class UsePressLatchTest {
    @Test void holdingOwnedPressDoesNotRetrigger() {
        var latch = new UsePressLatch();
        assertEquals(UsePressLatch.Edge.OWNED_PRESS, latch.update(true, true));
        for (int tick = 0; tick < 100; tick++) assertEquals(UsePressLatch.Edge.NONE, latch.update(true, true));
        assertTrue(latch.ownsPress());
        assertEquals(UsePressLatch.Edge.OWNED_RELEASE, latch.update(false, true));
        assertFalse(latch.ownsPress());
    }
    @Test void weaponSwitchOrEffectCancellationNeverTransfersAHeldPressToVanilla() {
        var latch = new UsePressLatch();
        latch.update(true, true);
        assertEquals(UsePressLatch.Edge.NONE, latch.update(true, false));
        assertTrue(latch.ownsPress());
        assertEquals(UsePressLatch.Edge.OWNED_RELEASE, latch.update(false, false));
        assertEquals(UsePressLatch.Edge.VANILLA_PRESS, latch.update(true, false));
        assertFalse(latch.ownsPress());
    }
    @Test void gainingWeaponEligibilityWhileAlreadyHeldRequiresAnotherPress() {
        var latch = new UsePressLatch();
        assertEquals(UsePressLatch.Edge.VANILLA_PRESS, latch.update(true, false));
        assertEquals(UsePressLatch.Edge.NONE, latch.update(true, true));
        assertFalse(latch.ownsPress());
        latch.update(false, true);
        assertEquals(UsePressLatch.Edge.OWNED_PRESS, latch.update(true, true));
    }
    @Test void nextIndependentPressCanCancelEffectWithoutReusingTheOldEdge() {
        var latch = new UsePressLatch();
        assertEquals(UsePressLatch.Edge.OWNED_PRESS, latch.update(true, true));
        assertEquals(UsePressLatch.Edge.OWNED_RELEASE, latch.update(false, true));
        assertEquals(UsePressLatch.Edge.OWNED_PRESS, latch.update(true, true));
        assertEquals(UsePressLatch.Edge.NONE, latch.update(true, false));
    }
    @Test void heldKeyBaselineAfterDisconnectDoesNotStartAWindowOnReconnect() {
        var latch = new UsePressLatch();
        latch.update(true, true);
        latch.reset(true);
        assertFalse(latch.ownsPress());
        assertEquals(UsePressLatch.Edge.NONE, latch.update(true, true));
        latch.update(false, true);
        assertEquals(UsePressLatch.Edge.OWNED_PRESS, latch.update(true, true));
    }
    @Test void shortPressReleaseBetweenTicksReportsBothEdges() {
        var latch = new UsePressLatch();
        assertEquals(UsePressLatch.Edge.OWNED_PRESS, latch.update(true, true));
        assertEquals(UsePressLatch.Edge.OWNED_RELEASE, latch.update(false, true));
        assertEquals(UsePressLatch.Edge.NONE, latch.update(false, true));
    }
}
