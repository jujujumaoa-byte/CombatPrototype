package dev.combatprototype.network;

import dev.combatprototype.threat.ThreatEvent;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BStepPresentationFeedbackTest {
    @Test
    void confirmedDodgeUsesTheSettledThreatKeyAndPrecision() {
        var subject = new CombatPresentationPayload.Subject(7, UUID.randomUUID(), 3);
        var normal = new ThreatEvent.Avoidance(new ThreatEvent.Key(15, 1), subject.entityUuid(),
                106, 100, ThreatEvent.Outcome.B_STEP_IMMUNE, ThreatEvent.Precision.NORMAL);
        var extreme = new ThreatEvent.Avoidance(new ThreatEvent.Key(16, 2), subject.entityUuid(),
                102, 100, ThreatEvent.Outcome.GEOMETRIC_AVOIDANCE, ThreatEvent.Precision.EXTREME);

        assertEquals(new CombatPresentationPayload.Feedback(subject, 15, 1, "b_step_dodge", -1),
                BStepPresentationFeedback.receipt(subject, normal));
        assertEquals(new CombatPresentationPayload.Feedback(subject, 16, 2, "b_step_dodge_extreme", -1),
                BStepPresentationFeedback.receipt(subject, extreme));
    }
}
