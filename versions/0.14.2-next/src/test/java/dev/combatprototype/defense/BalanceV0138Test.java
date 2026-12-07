package dev.combatprototype.defense;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BalanceV0138Test {
    @Test void refundHeldAtZeroCannotCarryIntoAnotherCastOrSurviveADerivative() {
        var timeline = new ParryTimeline();
        cast(timeline, 1, 100);
        for (int i = 0; i < 5; i++) assertTrue(timeline.refundKill(105, 60, false));
        assertEquals(0, timeline.ordinaryBalance(106));
        assertFalse(timeline.refundKill(106, 60, false));
        assertTrue(timeline.markDerived(timeline.activeActivation(), 106));
        assertEquals(500, timeline.ordinaryBalance(106));
        timeline.effectEnded(107);
        assertFalse(timeline.refundKill(107, 60, true));
        timeline.advance(607);
        cast(timeline, 2, 607);
        assertTrue(timeline.refundKill(607, 60, true));
        timeline.effectEnded(608);
        assertEquals(0, timeline.cooldownRemaining(608));
        cast(timeline, 3, 608);
        assertEquals(250, timeline.ordinaryBalance(608));
    }

    @Test void anAlreadyRunningCooldownHoldsDuringAnotherStopAndCanBeRefundedWhileHeld() {
        var timeline = new ParryTimeline();
        cast(timeline, 1, 100);
        timeline.effectEnded(102);
        timeline.pauseCooldown(112, true);
        assertEquals(240, timeline.cooldownRemaining(172));
        assertTrue(timeline.refundKill(172, 60, false));
        assertEquals(180, timeline.cooldownRemaining(220));
        timeline.pauseCooldown(220, false);
        assertEquals(179, timeline.cooldownRemaining(221));
        assertEquals(1, timeline.cooldownRemaining(399));
        assertEquals(0, timeline.cooldownRemaining(400));
    }

    @Test void fourServerTicksGiveOneAttemptAndNoReplay() {
        var available = new CounterStopWindow(true);
        assertTrue(available.press(10, 4));
        assertEquals(CounterStopWindow.Stage.WINDOW, available.stage(13));
        assertFalse(available.press(13, 4));
        assertEquals(CounterStopWindow.Stage.FAILED, available.stage(14));
        assertFalse(available.press(15, 4));
        assertTrue(available.owesPenalty());
        var ineligible = new CounterStopWindow(false);
        assertFalse(ineligible.press(10, 4));
        assertFalse(ineligible.owesPenalty());
    }

    @Test void unrelatedAttackExtensionCannotKeepAnExpiredSuccessRefundable() {
        var timeline = new ParryTimeline();
        cast(timeline, 1, 100);
        timeline.effectEnded(105);
        assertTrue(timeline.extendCooldown(350, 20));
        assertTrue(timeline.refundKill(354, 1, false));
        assertFalse(timeline.refundKill(355, 60, true));
        assertEquals(14, timeline.cooldownRemaining(355));
    }

    @Test void segmentFindsEarliestEntryEvenWhenBothEndpointsAreOutside() {
        assertEquals(.25, FlightBoundary.entry(-20, 0, 0, 40, 0, 0, 10), 1.0e-12);
        assertEquals(.5, FlightBoundary.entry(-20, 10, 0, 40, 0, 0, 10), 1.0e-12);
        assertEquals(Double.POSITIVE_INFINITY, FlightBoundary.entry(-20, 10.1, 0, 40, 0, 0, 10));
        assertEquals(Double.POSITIVE_INFINITY, FlightBoundary.entry(-20, 0, 0, 9, 0, 0, 10));
    }

    private static void cast(ParryTimeline timeline, long token, long now) {
        assertEquals(ParryTimeline.PressResult.OPENED, timeline.press(token, now));
        assertTrue(timeline.commit(timeline.reserve(now, false), now));
    }
}
