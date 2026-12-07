package dev.combatprototype.charge;

import dev.combatprototype.network.CombatPresentationSync.ActionPhase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChargePresentationTest {
    @Test
    void aShownHoldKeepsItsStartAndUsesTheCurrentHeartbeatDeadline() {
        var opened = new ActionPhase(37, "ux03_punch_charge", "charge", 110, 161);
        assertEquals(opened, ChargeManager.heldPunchPhase(37, 110, 110, 10));
        assertEquals(opened, ChargeManager.heldPunchPhase(37, 110, 160, 60));
        assertEquals(new ActionPhase(37, "ux03_punch_charge", "charge", 110, 181),
                ChargeManager.heldPunchPhase(37, 110, 120, 0));
    }
}
