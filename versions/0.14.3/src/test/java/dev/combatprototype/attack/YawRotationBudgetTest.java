package dev.combatprototype.attack;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class YawRotationBudgetTest {
    @Test void reversingCannotHideCumulativeMovementBehindTheFinalAngle() {
        var budget = new YawRotationBudget(0);
        assertEquals(30, budget.applyYaw(30));
        assertEquals(15, budget.applyYaw(0));
        assertEquals(45, budget.consumedDegrees());
        assertEquals(0, budget.remainingDegrees());
    }

    @Test void reversalAcrossTheStartUsesTheRemainingBudgetOnly() {
        var budget = new YawRotationBudget(0);
        assertEquals(20, budget.applyYaw(20));
        assertEquals(-5, budget.applyYaw(-20));
        assertEquals(45, budget.consumedDegrees());
    }

    @Test void wrappedSamplesAcrossTheBranchCutUseTheSmallPhysicalStep() {
        var budget = new YawRotationBudget(179);
        assertEquals(-179, budget.applyYaw(-179));
        assertEquals(179, budget.applyYaw(179));
        assertEquals(4, budget.consumedDegrees());
        assertEquals(41, budget.remainingDegrees());
    }

    @Test void exhaustedBudgetCannotBeRegainedByReversingDirection() {
        var budget = new YawRotationBudget(0);
        assertEquals(45, budget.applyDelta(45));
        assertEquals(45, budget.applyDelta(-45));
        assertEquals(45, budget.applyYaw(-45));
        assertEquals(45, budget.consumedDegrees());
    }

    @Test void rawFullTurnCannotBypassTheLimitByReturningToItsStartingDirection() {
        var positive = new YawRotationBudget(0);
        var negative = new YawRotationBudget(0);
        assertEquals(45, positive.applyDelta(360));
        assertEquals(-45, negative.applyDelta(-720));
        assertEquals(45, positive.consumedDegrees());
        assertEquals(45, negative.consumedDegrees());
    }

    @Test void manyTinyStepsNeverExceedTheLimit() {
        var budget = new YawRotationBudget(0);
        for (int i = 0; i < 1000; i++) budget.applyDelta(0.1);
        assertEquals(45, budget.consumedDegrees(), 1.0E-10);
        assertEquals(45, budget.yawDegrees(), 1.0E-10);
        assertEquals(0, budget.remainingDegrees());
    }

    @Test void initialYawNormalizesWithoutSpendingTheBudget() {
        var budget = new YawRotationBudget(719);
        assertEquals(-1, budget.yawDegrees());
        assertEquals(1, budget.applyYaw(1));
        assertEquals(2, budget.consumedDegrees());
    }

    @Test void eachSlashOwnsIndependentState() {
        var first = new YawRotationBudget(0);
        first.applyDelta(45);
        var second = new YawRotationBudget(90);
        assertEquals(45, second.remainingDegrees());
        assertEquals(60, second.applyDelta(-30));
        assertEquals(45, first.yawDegrees());
    }

    @Test void zeroBudgetKeepsItsInitialDirection() {
        var budget = new YawRotationBudget(10, 0);
        assertEquals(10, budget.applyDelta(20));
        assertEquals(10, budget.applyYaw(-70));
        assertEquals(0, budget.consumedDegrees());
    }

    @Test void malformedInputDoesNotCorruptAnExistingSession() {
        var budget = new YawRotationBudget(0);
        budget.applyDelta(20);
        assertThrows(IllegalArgumentException.class, () -> budget.applyDelta(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> budget.applyYaw(Double.POSITIVE_INFINITY));
        assertEquals(20, budget.yawDegrees());
        assertEquals(20, budget.consumedDegrees());
        assertThrows(IllegalArgumentException.class, () -> new YawRotationBudget(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new YawRotationBudget(0, -1));
    }

    @Test void finiteExtremeSampleStillProducesAFiniteBoundedResult() {
        var budget = new YawRotationBudget(-Double.MAX_VALUE);
        assertTrue(Double.isFinite(budget.applyYaw(Double.MAX_VALUE)));
        assertTrue(budget.consumedDegrees() <= 45);
        assertTrue(Double.isFinite(budget.applyDelta(Double.MAX_VALUE)));
        assertTrue(budget.consumedDegrees() <= 45);
    }
}
