package dev.combatprototype.playerrage;

import dev.combatprototype.playerrage.PlayerRageLedger.Candidate;
import org.junit.jupiter.api.Test;

import static dev.combatprototype.network.AwakeningPresentationPayload.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class AwakeningPresentationTest {
    @Test void rareNonlethalLineRequiresBothLossPatternsSustainedCombatAndCurrentLowHealth() {
        var both = new Candidate(620, 1, false, true, false, true);
        var nearDeath = new Candidate(620, 1, false, true, false, false);
        assertEquals(RARE_NEAR_DEATH, AwakeningCues.situation(both, 600, 2, 20));
        assertEquals(NEAR_DEATH, AwakeningCues.situation(both, 599, 2, 20));
        assertEquals(NEAR_DEATH, AwakeningCues.situation(both, 600, 2.01F, 20));
        assertEquals(NEAR_DEATH, AwakeningCues.situation(nearDeath, 600, 2, 20));
    }

    @Test void sustainedCombatUsesTheLongFightLineWithoutNearDeathEvidence() {
        var setbacks = new Candidate(620, 1, false, false, true, false);
        assertEquals(SETBACKS, AwakeningCues.situation(setbacks, 599, 16, 20));
        assertEquals(LONG_FIGHT, AwakeningCues.situation(setbacks, 600, 16, 20));
    }
}
