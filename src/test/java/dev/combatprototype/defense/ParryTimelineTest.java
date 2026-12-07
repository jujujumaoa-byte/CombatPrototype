package dev.combatprototype.defense;

import dev.combatprototype.network.CombatPresentationSync.ActionPhase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;
import static dev.combatprototype.defense.ParryTimeline.PressResult.*;
import static dev.combatprototype.defense.ParryTimeline.State.*;

class ParryTimelineTest {
    @Test void delayedOrdinaryGuardStartsOnAcceptanceAndRetainsTheInclusiveWindowDeadline() {
        var timeline = new ParryTimeline();
        assertEquals(OPENED, timeline.pressAt(12, 100, 104));
        assertEquals(new ActionPhase(12, "ux03_ordinary_parry", "guard", 104, 131),
                ParryManager.ordinaryGuard(timeline, 12, 104));
        assertEquals(IGNORED, timeline.press(13, 105));
        assertNull(ParryManager.ordinaryGuard(timeline, 13, 105));
        assertEquals(1, timeline.windowRemaining(12, 130));
        assertNull(ParryManager.ordinaryGuard(timeline, 12, 131));
    }

    @Test void compensatedOrClearedOrdinaryWindowDoesNotPublishAGuard() {
        var timeline = new ParryTimeline();
        assertEquals(OPENED, timeline.pressAt(12, 100, 104));
        assertTrue(timeline.commit(timeline.reserveAt(102, 104, false), 104));
        assertNull(ParryManager.ordinaryGuard(timeline, 12, 104));

        var canceled = new ParryTimeline();
        assertEquals(OPENED, canceled.press(13, 104));
        canceled.clear();
        assertNull(ParryManager.ordinaryGuard(canceled, 13, 104));
    }
    @Test void routedCooldownEdgeConsumesItsTokenWithoutOpeningAfterPerfectDodge() {
        var t = new ParryTimeline(); t.press(1, 100); t.advance(131);
        assertTrue(t.consumePress(2, 131)); assertEquals(COOLDOWN, t.state());
        assertEquals(20, t.cooldownRemaining(131));
        assertTrue(t.clearCooldown(131));
        assertTrue(t.consumePress(3, 131)); assertEquals(IDLE, t.state());
        assertEquals(IGNORED, t.press(3, 131));
        assertEquals(OPENED, t.press(4, 131));
    }
    @Test void routedRejectedTokenCannotReplayAndClockCannotRewind() {
        var t = new ParryTimeline();
        assertTrue(t.consumePress(5, 100)); assertFalse(t.consumePress(5, 101));
        assertFalse(t.consumePress(6, 99)); assertEquals(5, t.lastToken());
        assertEquals(IDLE, t.state()); assertEquals(OPENED, t.press(6, 101));
    }
    @Test void perfectDodgeClearsCooldownButKeepsReplayAndHistoricalBounds() {
        var t = new ParryTimeline(); t.press(5, 100); t.advance(131);
        assertEquals(COOLDOWN, t.state()); assertTrue(t.clearCooldown(132));
        assertEquals(IDLE, t.state()); assertEquals(IGNORED, t.press(5, 132));
        assertEquals(IGNORED, t.pressAt(6, 131, 132));
        assertEquals(OPENED, t.press(7, 132));
    }
    @Test void perfectDodgeClearDoesNotCancelAnActiveEffectOrWindow() {
        var t = new ParryTimeline(); t.press(1, 0);
        assertFalse(t.clearCooldown(1)); assertEquals(WINDOW, t.state());
        assertTrue(t.commit(t.reserve(1, false), 1));
        assertFalse(t.clearCooldown(2)); assertEquals(ACTIVE, t.state());
        assertTrue(t.effectEnded(3)); assertEquals(250, t.cooldownRemaining(3));
        assertTrue(t.clearCooldown(3)); assertFalse(t.clearCooldown(3));
    }
    @ParameterizedTest
    @CsvSource({"0,false,250", "0,true,500", "3,false,150", "13,true,300", "14,false,100", "30,true,200"})
    void eachTierAppliesItsOwnCooldownOnlyAtTheRealEnd(int hitAge, boolean derived, int cooldown) {
        var t = new ParryTimeline();
        t.press(1, 0);
        var activation = t.reserve(hitAge, false);
        assertFalse(t.markDerived(activation, hitAge));
        assertTrue(t.commit(activation, hitAge));
        t.advance(500); assertEquals(ACTIVE, t.state()); assertEquals(0, t.cooldownRemaining(500));
        if (derived) assertTrue(t.markDerived(activation, 500));
        assertTrue(t.effectEnded(500)); assertEquals(cooldown, t.cooldownRemaining(500));
        assertEquals(IGNORED, t.press(2, 500 + cooldown - 1));
        assertEquals(OPENED, t.press(3, 500 + cooldown));
    }
    @ParameterizedTest
    @CsvSource({"0,TIME_STOP", "1,TIME_STOP", "2,TIME_STOP", "3,PHASE", "4,PHASE", "12,PHASE", "13,PHASE", "14,DODGE", "30,DODGE"})
    void exactInclusiveWindowsSelectTheConfirmedOutcome(int age, ParryOutcome expected) {
        ParryTimeline timeline = new ParryTimeline();
        assertEquals(OPENED, timeline.press(1, 100));
        assertEquals(expected, timeline.reserve(100 + age, false).outcome());
    }

    @ParameterizedTest
    @ValueSource(ints = {0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30})
    void everyFallDamageTickSelectsOnlyDodge(int age) {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 0);
        assertEquals(ParryOutcome.DODGE, timeline.reserve(age, true).outcome());
    }

    @Test void tickThirtyIsValidAndTickThirtyOneBeginsTwentyTicksOfFailureCooldown() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 100);
        timeline.advance(130);
        assertEquals(WINDOW, timeline.state());
        assertEquals(30, timeline.windowElapsed(130));
        assertNull(timeline.reserve(131, false));
        assertEquals(COOLDOWN, timeline.state());
        assertEquals(20, timeline.cooldownRemaining(131));
        assertEquals(IGNORED, timeline.press(2, 150));
        assertEquals(1, timeline.cooldownRemaining(150));
        assertEquals(OPENED, timeline.press(3, 151));
    }

    @Test void delayedUpdateDoesNotDelayFailureCooldown() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 0);
        timeline.advance(500);
        assertEquals(IDLE, timeline.state());
        assertEquals(0, timeline.cooldownRemaining(500));
        assertEquals(OPENED, timeline.press(2, 500));
    }

    @Test void repeatedPressCannotRestartWindowAndDoesNotChangeItsOriginalToken() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 0);
        assertEquals(IGNORED, timeline.press(2, 4));
        var reserved = timeline.reserve(5, false);
        assertEquals(ParryOutcome.PHASE, reserved.outcome());
        assertEquals(1, reserved.token());
        assertEquals(2, timeline.lastToken());
    }

    @Test void reservationPreventsNestedDamageAndNestedInputUntilItIsResolved() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 100);
        var reservation = timeline.reserve(101, false);
        assertEquals(ACTIVATING, timeline.state());
        assertNull(timeline.reserve(101, false));
        assertEquals(IGNORED, timeline.press(2, 101));
        assertTrue(timeline.commit(reservation, 101));
        assertEquals(ACTIVE, timeline.state());
        assertFalse(timeline.commit(reservation, 101));
        assertNull(timeline.reserve(102, false));
    }

    @Test void unavailableEffectAbortsWithoutSuccessAndDoesNotExtendWindow() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 0);
        var first = timeline.reserve(1, false);
        assertFalse(timeline.effectEnded(1));
        assertTrue(timeline.abort(first, 1));
        assertEquals(WINDOW, timeline.state());
        assertNull(timeline.activeOutcome());
        var later = timeline.reserve(6, false);
        assertEquals(ParryOutcome.PHASE, later.outcome());
        assertTrue(timeline.abort(later, 31));
        assertEquals(COOLDOWN, timeline.state());
        assertEquals(20, timeline.cooldownRemaining(31));
    }

    @Test void staleReservationCannotCommitOrAbortANewerAttempt() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 0);
        var old = timeline.reserve(0, false);
        assertTrue(timeline.abort(old, 0));
        var current = timeline.reserve(1, false);
        assertNotEquals(old.id(), current.id());
        assertFalse(timeline.commit(old, 1));
        assertFalse(timeline.abort(old, 1));
        assertTrue(timeline.commit(current, 1));
    }

    @Test void successCooldownStartsOnlyAtTheRealEffectEnd() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 0);
        assertTrue(timeline.commit(timeline.reserve(0, false), 0));
        timeline.advance(299);
        assertEquals(ACTIVE, timeline.state());
        assertEquals(0, timeline.cooldownRemaining(299));
        assertEquals(CANCEL_REQUESTED, timeline.press(2, 300));
        assertEquals(ACTIVE, timeline.state());
        assertTrue(timeline.effectEnded(300));
        assertEquals(250, timeline.cooldownRemaining(300));
        assertEquals(IGNORED, timeline.press(3, 549));
        assertEquals(OPENED, timeline.press(4, 550));
    }

    @ParameterizedTest
    @CsvSource({"0,CANCEL_REQUESTED", "5,CANCEL_REQUESTED", "14,IGNORED"})
    void rightClickCancellationIsSeparateFromStartingAnotherWindow(int age, ParryTimeline.PressResult result) {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 0);
        var activation = timeline.reserve(age, false);
        timeline.commit(activation, age);
        assertEquals(result, timeline.press(2, age + 1));
        assertEquals(ACTIVE, timeline.state());
        assertFalse(timeline.commit(activation, age + 1));
        assertEquals(IGNORED, timeline.press(2, age + 1));
    }

    @Test void cooldownAndWindowRejectedTokensCannotReplayAfterTheyBecomeEligible() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 0);
        assertEquals(IGNORED, timeline.press(2, 4));
        assertEquals(IGNORED, timeline.press(3, 35));
        timeline.advance(51);
        assertEquals(IGNORED, timeline.press(2, 51));
        assertEquals(IGNORED, timeline.press(3, 51));
        assertEquals(OPENED, timeline.press(4, 51));
    }

    @Test void lifecycleCleanupPreservesConnectionReplayProtectionAndInvalidatesPendingAttempt() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(50, 0);
        var pending = timeline.reserve(1, false);
        timeline.clear();
        assertEquals(IDLE, timeline.state());
        assertNull(timeline.activeOutcome());
        assertFalse(timeline.commit(pending, 1));
        assertEquals(IGNORED, timeline.press(50, 1));
        assertEquals(OPENED, timeline.press(51, 1));
    }

    @Test void backwardsClockCannotRefundWindowOrAcceptAReplayedMutation() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 100);
        timeline.advance(110);
        assertFalse(timeline.advance(109));
        assertNull(timeline.reserve(104, false));
        assertEquals(IGNORED, timeline.press(2, 105));
        assertEquals(1, timeline.lastToken());
        assertEquals(ParryOutcome.DODGE, timeline.reserve(114, false).outcome());
    }

    @Test void elapsedAndFailureDeadlineRemainSafeAcrossLongOverflow() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, Long.MIN_VALUE);
        timeline.advance(Long.MAX_VALUE);
        assertEquals(IDLE, timeline.state());
        assertEquals(OPENED, timeline.press(2, Long.MAX_VALUE));
        assertEquals(ParryOutcome.TIME_STOP, timeline.reserve(Long.MAX_VALUE, false).outcome());
    }

    @Test void cooldownCloseToMaximumTickDoesNotOverflowIntoAnImmediateExpiry() {
        ParryTimeline timeline = new ParryTimeline();
        long start = Long.MAX_VALUE - 10;
        timeline.press(1, start);
        timeline.commit(timeline.reserve(start, false), start);
        timeline.effectEnded(start);
        timeline.advance(Long.MAX_VALUE);
        assertEquals(COOLDOWN, timeline.state());
        assertEquals(240, timeline.cooldownRemaining(Long.MAX_VALUE));
    }

    @Test void configurableBoundariesAndZeroCooldownsRemainConsistent() {
        ParryTimeline timeline = new ParryTimeline(1, 3, 6, 0, 0);
        timeline.press(1, 0);
        assertEquals(ParryOutcome.PHASE, timeline.reserve(2, false).outcome());
        timeline.clear();
        timeline.press(2, 2);
        timeline.advance(9);
        assertEquals(IDLE, timeline.state());
        timeline.press(3, 9);
        timeline.commit(timeline.reserve(9, false), 9);
        timeline.effectEnded(9);
        assertEquals(IDLE, timeline.state());
    }

    @Test void malformedConfigurationAndInvalidTokensAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new ParryTimeline(-1, 10, 20, 10, 20));
        assertThrows(IllegalArgumentException.class, () -> new ParryTimeline(4, 4, 20, 10, 20));
        assertThrows(IllegalArgumentException.class, () -> new ParryTimeline(4, 10, 10, 10, 20));
        assertThrows(IllegalArgumentException.class, () -> new ParryTimeline(4, 10, 20, -1, 20));
        ParryTimeline timeline = new ParryTimeline();
        assertEquals(IGNORED, timeline.press(0, 0));
        assertEquals(IGNORED, timeline.press(Long.MIN_VALUE, 0));
        assertNull(timeline.reserve(0, false));
        assertFalse(timeline.commit(null, 0));
        assertFalse(timeline.abort(null, 0));
        assertFalse(timeline.effectEnded(0));
    }

    @ParameterizedTest
    @CsvSource({"0,TIME_STOP", "1,TIME_STOP", "2,TIME_STOP", "3,PHASE", "4,PHASE", "12,PHASE", "13,PHASE", "14,DODGE", "30,DODGE"})
    void historicalHitUsesOriginalInputAgeEvenAfterTheWindowWouldHaveExpired(int age, ParryOutcome outcome) {
        ParryTimeline timeline = new ParryTimeline();
        timeline.advance(130);
        assertEquals(OPENED, timeline.pressAt(1, 100, 140));
        var activation = timeline.reserveAt(100 + age, 140, false);
        assertNotNull(activation);
        assertEquals(outcome, activation.outcome());
        assertTrue(timeline.commit(activation, 140));
        assertEquals(ACTIVE, timeline.state());
        assertEquals(IGNORED, timeline.pressAt(1, 100, 140));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 5, 20})
    void historicalFallAlwaysSelectsDodge(int age) {
        ParryTimeline timeline = new ParryTimeline();
        timeline.pressAt(1, 100, 130);
        assertEquals(ParryOutcome.DODGE, timeline.reserveAt(100 + age, 130, true).outcome());
    }

    @Test void mappedInputLeavesOnlyItsOriginalRemainingWindowForFutureDamage() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.advance(100);
        assertEquals(OPENED, timeline.pressAt(1, 90, 100));
        assertEquals(10, timeline.windowElapsed(100));
        timeline.advance(120);
        var activation = timeline.reserve(120, false);
        assertNotNull(activation);
        assertEquals(ParryOutcome.DODGE, activation.outcome());
        assertTrue(timeline.abort(activation, 120));
        assertNull(timeline.reserve(121, false));
        assertEquals(20, timeline.cooldownRemaining(121));
    }

    @Test void aLateWindowWithoutARealHistoricalHitExpiresOnItsOriginalSchedule() {
        ParryTimeline timeline = new ParryTimeline();
        assertEquals(OPENED, timeline.pressAt(1, 100, 135));
        assertTrue(timeline.advance(135));
        assertEquals(COOLDOWN, timeline.state());
        assertEquals(16, timeline.cooldownRemaining(135));
        assertNull(timeline.reserveAt(100, 135, false));
        timeline.advance(151);
        assertEquals(IDLE, timeline.state());
    }

    @Test void abortedHistoricalActivationCannotExtendAWindowOrTurnFailureIntoSuccessCooldown() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.pressAt(1, 100, 150);
        var activation = timeline.reserveAt(104, 150, false);
        assertTrue(timeline.abort(activation, 150));
        assertEquals(COOLDOWN, timeline.state());
        assertEquals(1, timeline.cooldownRemaining(150));
        assertFalse(timeline.commit(activation, 150));
        assertFalse(timeline.effectEnded(150));
        assertEquals(OPENED, timeline.pressAt(2, 151, 151));
    }

    @Test void oldInputCannotCrossThePreviousFailureCooldownEvenAfterReceiptBecomesIdle() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 0);
        timeline.advance(100);
        assertEquals(IDLE, timeline.state());
        assertEquals(IGNORED, timeline.pressAt(2, 50, 100));
        assertEquals(2, timeline.lastToken());
        assertEquals(IGNORED, timeline.pressAt(2, 51, 100));
        assertEquals(OPENED, timeline.pressAt(3, 51, 100));
        assertEquals(ParryOutcome.TIME_STOP, timeline.reserveAt(51, 100, false).outcome());
    }

    @Test void oldInputCannotCrossARealSuccessCooldown() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 0);
        timeline.commit(timeline.reserve(0, false), 0);
        timeline.effectEnded(100);
        timeline.advance(350);
        assertEquals(IGNORED, timeline.pressAt(2, 349, 350));
        assertEquals(OPENED, timeline.pressAt(3, 350, 350));
        assertNotNull(timeline.reserveAt(350, 350, false));
    }

    @Test void historicalInputDuringAnUnfinishedCooldownRemainsRejectedAndConsumed() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 0);
        timeline.advance(35);
        assertEquals(IGNORED, timeline.pressAt(2, 0, 35));
        assertNull(timeline.reserveAt(4, 35, false));
        timeline.advance(51);
        assertEquals(IGNORED, timeline.pressAt(2, 51, 51));
        assertEquals(OPENED, timeline.pressAt(3, 51, 51));
    }

    @Test void cleanupCreatesAHistoryBarrierWithoutDiscardingReplayProtection() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.advance(100);
        timeline.clear();
        assertEquals(IGNORED, timeline.pressAt(1, 99, 120));
        assertEquals(IGNORED, timeline.pressAt(1, 100, 120));
        assertEquals(OPENED, timeline.pressAt(2, 100, 120));
        assertNotNull(timeline.reserveAt(101, 120, false));
    }

    @Test void historicalHitMustBeInsideTheOriginalWindowAndNotInTheFuture() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.pressAt(1, 100, 110);
        assertNull(timeline.reserveAt(99, 110, false));
        assertNull(timeline.reserveAt(111, 110, false));
        assertNull(timeline.reserveAt(131, 140, false));
        assertNotNull(timeline.reserveAt(130, 140, false));
    }

    @Test void historicalReservationBlocksNestedCompensationUntilCommitOrAbort() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.pressAt(1, 100, 130);
        var activation = timeline.reserveAt(100, 130, false);
        assertNull(timeline.reserveAt(101, 130, false));
        assertEquals(IGNORED, timeline.pressAt(2, 101, 130));
        assertTrue(timeline.commit(activation, 130));
        assertFalse(timeline.commit(activation, 130));
        assertNull(timeline.reserveAt(102, 130, false));
    }

    @Test void aBackdatedActiveCancelDoesNotOpenAnotherWindowOrRewindTheActualEffectEnd() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.press(1, 100);
        timeline.commit(timeline.reserve(100, false), 100);
        assertEquals(CANCEL_REQUESTED, timeline.pressAt(2, 90, 150));
        assertEquals(ACTIVE, timeline.state());
        assertNull(timeline.reserveAt(94, 150, false));
        assertTrue(timeline.effectEnded(150));
        assertEquals(250, timeline.cooldownRemaining(150));
        assertEquals(IGNORED, timeline.pressAt(2, 170, 170));
    }

    @Test void aFutureMappedInputIsConsumedWithoutOpeningAWindow() {
        ParryTimeline timeline = new ParryTimeline();
        assertEquals(IGNORED, timeline.pressAt(1, 101, 100));
        assertEquals(IDLE, timeline.state());
        assertEquals(1, timeline.lastToken());
        assertEquals(IGNORED, timeline.pressAt(1, 100, 100));
        assertEquals(OPENED, timeline.pressAt(2, 100, 100));
    }

    @Test void backwardReceiptCannotMutateOrConsumeHistoricalInput() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.advance(120);
        assertEquals(IGNORED, timeline.pressAt(1, 100, 119));
        assertEquals(0, timeline.lastToken());
        assertEquals(OPENED, timeline.pressAt(1, 100, 120));
        assertNull(timeline.reserveAt(102, 119, false));
        assertEquals(ParryOutcome.TIME_STOP, timeline.reserveAt(102, 120, false).outcome());
    }

    @Test void branchIdentityAndLateTerminationCannotAffectTheNextParry() {
        var t = new ParryTimeline();
        t.press(1, 0);
        var first = t.reserve(0, false);
        assertTrue(t.commit(first, 0));
        assertTrue(t.markDerived(first, 1));
        assertTrue(t.effectEnded(1));
        assertEquals(500, t.cooldownRemaining(1));
        assertTrue(t.clearCooldown(2));
        assertFalse(t.effectEnded(2));
        assertEquals(0, t.cooldownRemaining(2));
        t.press(2, 3);
        var second = t.reserve(3, false);
        assertTrue(t.commit(second, 3));
        assertFalse(t.markDerived(first, 3));
        assertTrue(t.effectEnded(4));
        assertEquals(250, t.cooldownRemaining(4));
    }

    @Test void attackFloorTakesTheLongerDeadlineAndSurvivesTransientCleanup() {
        var t = new ParryTimeline();
        assertTrue(t.extendCooldown(10, 20));
        assertEquals(COOLDOWN, t.state());
        assertFalse(t.extendCooldown(12, 15));
        assertEquals(18, t.cooldownRemaining(12));
        t.clear();
        assertEquals(18, t.cooldownRemaining(12));
        assertTrue(t.clearCooldown(13));
        assertTrue(t.extendCooldown(14, 20));
        assertEquals(20, t.cooldownRemaining(14));
        assertEquals(IGNORED, t.press(1, 33));
        assertEquals(OPENED, t.press(2, 34));
        assertTrue(t.commit(t.reserve(34, false), 34));
        assertTrue(t.extendCooldown(35, 20));
        assertEquals(ACTIVE, t.state());
        assertTrue(t.effectEnded(36));
        assertEquals(250, t.cooldownRemaining(36));
        assertFalse(t.extendCooldown(37, 20));
        assertEquals(249, t.cooldownRemaining(37));
    }

    @Test void lateIgnitionUsesTheOriginalEffectEndAndCannotResurrectAClearedCooldown() {
        var timeline = new ParryTimeline();
        timeline.press(1, 0);
        var source = timeline.reserve(0, false);
        assertTrue(timeline.commit(source, 0));
        assertTrue(timeline.markDerived(source, 2, ParryCost.STOP_GRIP));
        assertTrue(timeline.effectEnded(10));
        assertEquals(600, timeline.cooldownRemaining(10));
        assertTrue(timeline.lateCost(source, 30, ParryCost.IGNITE));
        assertEquals(680, timeline.cooldownRemaining(30));
        assertFalse(timeline.lateCost(source, 31, ParryCost.IGNITE));
        assertTrue(timeline.clearCooldown(32));
        assertFalse(timeline.lateCost(source, 33, ParryCost.IGNITE));
        assertEquals(0, timeline.cooldownRemaining(33));
    }

    @Test void extremeHistoricalTicksCannotOverflowIntoAnEligibleHit() {
        ParryTimeline timeline = new ParryTimeline();
        timeline.pressAt(1, Long.MIN_VALUE, Long.MAX_VALUE);
        assertNull(timeline.reserveAt(Long.MAX_VALUE, Long.MAX_VALUE, false));
        assertEquals(ParryOutcome.TIME_STOP, timeline.reserveAt(Long.MIN_VALUE, Long.MAX_VALUE, false).outcome());
    }
}
