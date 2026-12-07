package dev.combatprototype.visuals.presentation;

import static dev.combatprototype.visuals.presentation.CombatPresentationClient.Channel.DEFENSE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.combatprototype.visuals.presentation.CombatPresentationClient.Feedback;
import dev.combatprototype.visuals.presentation.CombatPresentationClient.Phase;
import dev.combatprototype.visuals.presentation.CombatPresentationClient.Subject;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BStepDodgeFeedbackTest {
    private static final Subject SUBJECT = new Subject(7, UUID.randomUUID(), 1);
    private static final Feedback DODGE = new Feedback(42, 2, "b_step_dodge", -1);

    @Test
    void protectionAloneAndUnrelatedFeedbackNeverDispatchDodgeAudio() {
        var state = new CombatPresentationState();
        var tracked = state.subject(SUBJECT, 1);
        var hit = new Feedback(44, 2, "basic_parry_hit", 9);
        state.phase(tracked, DEFENSE, new Phase(101, "b_step", "", 100, 110, true, "confirmed"),
                1, 100, 0);
        state.feedback(tracked, hit, 2, 100, 0);

        assertTrue(state.drain(state.feedback, 0, ignored -> true, BStepDodgeFeedback::accepts).isEmpty());
        assertEquals(hit, state.drain(state.feedback, 0, ignored -> true).getFirst().event());
    }

    @Test
    void repeatedOrReplacedResultsDoNotReplayAndExtremeKeepsItsOwnCue() {
        var state = new CombatPresentationState();
        var tracked = state.subject(SUBJECT, 1);
        state.feedback(tracked, DODGE, 1, 103, 0);
        state.feedback(tracked, DODGE, 2, 103, 0);

        var receipts = state.drain(state.feedback, 0, ignored -> true, BStepDodgeFeedback::accepts);
        assertEquals(1, receipts.size());
        assertEquals(BStepDodgeFeedback.Cue.DODGE, BStepDodgeFeedback.cueFor(receipts.getFirst().event()));
        var extreme = new Feedback(43, 0, "b_step_dodge_extreme", -1);
        assertEquals(BStepDodgeFeedback.Cue.EXTREME, BStepDodgeFeedback.cueFor(extreme));
        assertNull(BStepDodgeFeedback.cueFor(new Feedback(0, 0, "b_step_dodge", -1)));

        state.feedback(tracked, extreme, 3, 104, 0);
        state.subject(new Subject(SUBJECT.entityId(), SUBJECT.uuid(), 2), 4);
        assertTrue(state.drain(state.feedback, 0, ignored -> true, BStepDodgeFeedback::accepts).isEmpty());
    }
}
