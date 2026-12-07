package dev.combatprototype.visuals.presentation;

import static dev.combatprototype.visuals.presentation.CombatPresentationClient.Channel.ACTION;
import static dev.combatprototype.visuals.presentation.CombatPresentationClient.Channel.DEFENSE;
import static dev.combatprototype.visuals.presentation.CombatPresentationClient.Status.ACTIVE;
import static dev.combatprototype.visuals.presentation.CombatPresentationClient.Status.INACTIVE;
import static dev.combatprototype.visuals.presentation.CombatPresentationClient.Status.UNKNOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.combatprototype.visuals.presentation.CombatPresentationClient.Availability;
import dev.combatprototype.visuals.presentation.CombatPresentationClient.Feedback;
import dev.combatprototype.visuals.presentation.CombatPresentationClient.Phase;
import dev.combatprototype.visuals.presentation.CombatPresentationClient.Score;
import dev.combatprototype.visuals.presentation.CombatPresentationClient.Subject;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

final class CombatPresentationClockTest {
    private static final String B_STEP = "b_step";
    private static final UUID SESSION = new UUID(1, 0);
    private static final Subject SUBJECT = new Subject(7, new UUID(0, 7), 1);

    @Test
    void lateSnapshotUsesRemainingTicksAndExpiresAtTheFirstExclusiveEndTick() {
        var state = new CombatPresentationState();
        state.pulse(20, 108, 0);
        var tracked = state.subject(SUBJECT, 10);
        state.phase(tracked, DEFENSE, phase(1, 100, 110), 10, 105, 0);

        var frame = state.frame(tracked, DEFENSE, B_STEP, 0);
        assertEquals(ACTIVE, frame.status());
        assertEquals(8, frame.elapsedTicks());
        assertEquals(2, frame.remainingTicks());
        assertSame(frame.lease(), state.frame(tracked, DEFENSE, B_STEP, ms(70)).lease());

        state.pulse(21, 109, ms(80));
        assertEquals(1, state.frame(tracked, DEFENSE, B_STEP, ms(80)).remainingTicks());
        state.pulse(22, 110, ms(150));
        var expired = state.frame(tracked, DEFENSE, B_STEP, ms(150));
        assertEquals(INACTIVE, expired.status());
        assertEquals(0, expired.remainingTicks());
        assertNull(expired.lease());
    }

    @Test
    void lowTpsJitterAndPulseBacklogNeverAdvanceAFrameBeyondTheLastVerifiedTick() {
        var state = new CombatPresentationState();
        state.pulse(1, 10, 0);
        var tracked = state.subject(SUBJECT, 2);
        state.phase(tracked, ACTION, phase(1, 10, 16), 2, 10, 0);
        state.pulse(3, 11, ms(190));
        state.advance(ms(400));
        assertEquals(11, state.frame(tracked, ACTION, B_STEP, ms(400)).verifiedTick());

        state.pulse(4, 12, ms(410));
        state.pulse(5, 13, ms(410));
        state.pulse(6, 14, ms(411));
        state.pulse(6, 15, ms(700));
        state.pulse(7, 14, ms(900));
        state.advance(ms(950));
        var frame = state.frame(tracked, ACTION, B_STEP, ms(950));
        assertEquals(ACTIVE, frame.status());
        assertEquals(14, frame.verifiedTick());
        assertEquals(2, frame.remainingTicks());
        assertEquals(1.0, state.sample(ms(950)).decorativeSubtick());

        state.advance(ms(2411));
        assertEquals(UNKNOWN, state.frame(tracked, ACTION, B_STEP, ms(2411)).status());
        assertTrue(state.sample(ms(2411)).remainingTicks(16).isEmpty());
    }

    @Test
    void anUnknownCooldownDeadlineNeverAppearsReady() {
        var clock = new CombatPresentationClock();
        assertTrue(clock.sample(0).remainingTicks(10).isEmpty());
        assertTrue(clock.pulse(1, 10, 0));
        var sample = clock.sample(ms(150));
        assertEquals(OptionalLong.empty(), sample.remainingTicks(-1));
        assertEquals(OptionalLong.of(0), sample.remainingTicks(10));
        assertEquals(OptionalLong.of(1), sample.remainingTicks(11));
        assertFalse(clock.pulse(2, 10, ms(240)));
        assertTrue(clock.sample(ms(250)).remainingTicks(11).isEmpty());
    }

    @Test
    void aSameGenerationTrackingSnapshotCanResumeAnUncancelledInstance() {
        var state = new CombatPresentationState();
        var tracked = state.subject(SUBJECT, 10);
        Phase phase = phase(4, 100, 110);
        state.phase(tracked, DEFENSE, phase, 10, 101, 0);
        var first = state.frame(tracked, DEFENSE, B_STEP, 0);

        state.pulse(30, 103, ms(30));
        state.retire(tracked, 20, 102, ms(31));
        assertEquals(UNKNOWN, state.frame(tracked, DEFENSE, B_STEP, ms(31)).status());
        assertNull(state.subject(SUBJECT, 19));
        assertSame(tracked, state.subject(SUBJECT, 21));
        state.phase(tracked, DEFENSE, phase, 21, 103, ms(32));
        var resumed = state.frame(tracked, DEFENSE, B_STEP, ms(32));
        assertEquals(ACTIVE, resumed.status());
        assertEquals(7, resumed.remainingTicks());
        assertNotSame(first.lease(), resumed.lease());

        state.phase(tracked, DEFENSE, cancel(4, 100, 103), 22, 103, ms(33));
        state.phase(tracked, DEFENSE, phase, 23, 103, ms(34));
        assertEquals(INACTIVE, state.frame(tracked, DEFENSE, B_STEP, ms(34)).status());
    }

    @Test
    void afterSilenceOnlyARecoveryHeartbeatCanExposeAStillValidPhase() {
        var state = new CombatPresentationState();
        state.pulse(1, 100, 0);
        var tracked = state.subject(SUBJECT, 2);
        state.phase(tracked, DEFENSE, phase(4, 100, 104), 2, 100, 0);
        var initial = state.frame(tracked, DEFENSE, B_STEP, 0);

        state.advance(ms(500));
        state.phase(tracked, ACTION, phase(27, 101, 102), 3, 101, ms(500));
        assertEquals(UNKNOWN, state.frame(tracked, DEFENSE, B_STEP, ms(500)).status());
        state.pulse(4, 101, ms(501));
        var recovered = state.frame(tracked, DEFENSE, B_STEP, ms(501));
        assertEquals(ACTIVE, recovered.status());
        assertEquals(3, recovered.remainingTicks());
        assertNotSame(initial.lease(), recovered.lease());
    }

    @Test
    void aFreshHeartbeatCannotMakeBackloggedFeedbackFresh() {
        var state = new CombatPresentationState();
        state.pulse(1, 100, 0);
        var tracked = state.subject(SUBJECT, 2);
        state.feedback(tracked, new Feedback(41, 1, "hit", 8), 2, 100, 0);
        state.advance(ms(500));
        state.pulse(4, 101, ms(500));
        state.feedback(tracked, new Feedback(41, 2, "hit", 8), 5, 100, ms(501));
        state.feedback(tracked, new Feedback(41, 3, "hit", 8), 6, 101, ms(501));
        assertTrue(state.drain(state.feedback, ms(501), subject -> true).isEmpty());

        var current = new Feedback(19, 1, "hit", 8);
        state.feedback(tracked, current, 7, 102, ms(502));
        state.pulse(8, 102, ms(503));
        assertEquals(List.of(current), state.drain(state.feedback, ms(503), subject -> true).stream()
                .map(receipt -> receipt.event()).toList());
    }

    @Test
    void streamsRejectOldGenerationsInstancesAndFeedbackDuplicatesIndependently() {
        var state = new CombatPresentationState();
        var tracked = state.subject(SUBJECT, 1);
        state.phase(tracked, ACTION, phase(800, 100, 111), 1, 100, 0);
        state.phase(tracked, ACTION, cancel(799, 99, 100), 2, 100, 0);
        assertEquals(ACTIVE, state.frame(tracked, ACTION, B_STEP, 0).status());

        var hit = new Feedback(2, 1, "hit", 5);
        var otherTarget = new Feedback(2, 1, "hit", 6);
        var otherResult = new Feedback(2, 1, "blocked", 5);
        state.feedback(tracked, hit, 3, 100, 0);
        state.feedback(tracked, hit, 4, 100, 0);
        state.feedback(tracked, otherTarget, 5, 100, 0);
        state.feedback(tracked, otherResult, 6, 100, 0);
        assertEquals(List.of(hit, otherTarget, otherResult), state.drain(state.feedback, 0, subject -> true).stream()
                .map(receipt -> receipt.event()).toList());

        var newSubject = new Subject(SUBJECT.entityId(), SUBJECT.uuid(), 2);
        assertNotSame(tracked, state.subject(newSubject, 7));
        assertNull(state.subject(SUBJECT, 8));
    }

    @Test
    void reloadIssuesFreshLeasesAndRejectsPreviouslyConsumedOrQueuedReceipts() {
        var state = new CombatPresentationState();
        var tracked = state.subject(SUBJECT, 1);
        state.phase(tracked, ACTION, phase(3, 100, 105), 1, 100, 0);
        var oldLease = state.frame(tracked, ACTION, B_STEP, 0).lease();
        var feedback = new Feedback(10, 1, "hit", 8);
        var score = new Score(1, "parry", 10, "settled", 0);
        state.availability(tracked, new Availability(B_STEP, "accepted", "confirmed", -1), 2, 100, 0);
        state.feedback(tracked, feedback, 3, 100, 0);
        state.score(tracked, score, 4, 100, 0);

        state.invalidateLayers();
        var newLease = state.frame(tracked, ACTION, B_STEP, 0).lease();
        assertNotNull(newLease);
        assertNotSame(oldLease, newLease);
        state.feedback(tracked, feedback, 5, 100, 0);
        state.score(tracked, score, 6, 100, 0);
        assertTrue(state.drain(state.feedback, 0, subject -> true).isEmpty());
        assertTrue(state.drain(state.availability, 0, subject -> true).isEmpty());
        assertTrue(state.drain(state.scores, 0, subject -> true).isEmpty());
    }

    @Test
    void tickPruningDropsUndrainedReceiptsOnlyAfterTheVerifiedAgeHorizon() {
        var state = new CombatPresentationState();
        var tracked = state.subject(SUBJECT, 1);
        var input = new Availability(B_STEP, "accepted", "confirmed", -1);
        var score = new Score(1, "parry", 10, "settled", 0);
        var oldHit = new Feedback(10, 1, "hit", 8);
        var eligibleHit = new Feedback(11, 1, "hit", 8);
        state.availability(tracked, input, 1, 100, 0);
        state.score(tracked, score, 2, 100, 0);
        state.feedback(tracked, oldHit, 3, 100, 0);
        state.feedback(tracked, eligibleHit, 4, 101, 0);

        state.pulse(5, 109, ms(50));
        state.prune(ms(50));
        assertTrue(state.availability.isEmpty());
        assertTrue(state.scores.isEmpty());
        assertEquals(List.of(eligibleHit), state.drain(state.feedback, ms(50), subject -> true).stream()
                .map(receipt -> receipt.event()).toList());
    }

    @Test
    void expiredTrackingTombstonesKeepAnOrderingFloorUntilConnectionReplacement() {
        var state = new CombatPresentationState();
        assertTrue(state.session(SESSION));
        var tracked = state.subject(SUBJECT, 2);
        state.retire(tracked, 3, 100, 0);
        state.pulse(100, 180, ms(50));
        state.prune(ms(50));
        assertFalse(state.subjects.containsKey(SUBJECT.entityId()));
        assertNull(state.subject(SUBJECT, 2));
        assertNotNull(state.subject(SUBJECT, 4));

        state.changeLevel(true);
        assertTrue(state.session(SESSION));
        assertNull(state.subject(SUBJECT, 4));
        assertNull(state.subject(SUBJECT, 99));
        assertNotNull(state.subject(SUBJECT, 101));
        state.changeLevel(false);
        assertTrue(state.session(SESSION));
        assertNotNull(state.subject(SUBJECT, 2));
    }

    private static Phase phase(long instance, long start, long end) {
        return new Phase(instance, B_STEP, "protection", start, end, true, "confirmed");
    }

    private static Phase cancel(long instance, long start, long end) {
        return new Phase(instance, B_STEP, "protection", start, end, false, "cancelled");
    }

    private static long ms(long milliseconds) {
        return TimeUnit.MILLISECONDS.toNanos(milliseconds);
    }
}
