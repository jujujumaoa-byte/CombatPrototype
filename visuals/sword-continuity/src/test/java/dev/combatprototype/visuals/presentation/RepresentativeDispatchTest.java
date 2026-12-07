package dev.combatprototype.visuals.presentation;

import static dev.combatprototype.visuals.presentation.CombatPresentationClient.Channel.ACTION;
import static org.junit.jupiter.api.Assertions.*;

import dev.combatprototype.visuals.presentation.CombatPresentationClient.Phase;
import dev.combatprototype.visuals.presentation.CombatPresentationClient.Status;
import dev.combatprototype.visuals.presentation.CombatPresentationClient.Subject;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class RepresentativeDispatchTest {
    private static Phase phase(long instance, String action, String phase, boolean active) {
        return new Phase(instance, action, phase, 10, 30, active, "");
    }

    @Test void rejectedPhaseCannotMutateWindowAndRedirectCannotReturnToOldKind() {
        var state = new CombatPresentationState();
        var tracked = state.subject(new Subject(1, new UUID(1, 1), 1), 1);
        state.phase(tracked, ACTION, phase(7, "ux03_punch_left", "windup", true), 1, 10, 0);
        state.phase(tracked, ACTION, phase(7, "ux03_punch_right", "windup", true), 2, 10, 0);
        state.phase(tracked, ACTION, phase(7, "ux03_punch_left", "windup", true), 3, 10, 0);
        assertEquals("ux03_punch_right", state.representativeFrame(tracked, 0).phase().kind());
        state.phase(tracked, ACTION, phase(7, "ux03_punch_right", "recovery", true), 4, 10, 0);
        state.phase(tracked, ACTION, phase(7, "ux03_punch_right", "windup", true), 5, 10, 0);
        assertEquals("recovery", state.representativeFrame(tracked, 0).phase().phase());
    }

    @Test void replacingOrCancellingNeverRestoresAnOldGroup() {
        var state = new CombatPresentationState();
        var tracked = state.subject(new Subject(1, new UUID(1, 1), 1), 1);
        state.phase(tracked, ACTION, phase(7, "ux03_punch_left", "windup", true), 1, 10, 0);
        state.phase(tracked, ACTION, phase(2, "ux03_b_step_left", "step", true), 2, 10, 0);
        state.phase(tracked, ACTION, phase(7, "ux03_punch_left", "windup", true), 3, 10, 0);
        assertEquals("ux03_b_step_left", state.representativeFrame(tracked, 0).phase().kind());
        state.phase(tracked, ACTION, phase(2, "ux03_b_step_left", "step", false), 4, 10, 0);
        state.phase(tracked, ACTION, phase(2, "ux03_b_step_left", "step", true), 5, 10, 0);
        assertEquals(CombatPresentationClient.Status.UNKNOWN, state.representativeFrame(tracked, 0).status());
    }

    @Test void heldChargeRefreshKeepsItsPoseAndSameTokenReleaseSupersedesIt() {
        for (String release : List.of("ux03_punch_half", "ux03_punch_full")) {
            var state = new CombatPresentationState();
            var tracked = state.subject(new Subject(1, new UUID(1, 1), 1), 1);
            String charge = "ux03_punch_charge";
            state.phase(tracked, ACTION, new Phase(42, charge, "charge", 10, 70, true, "started"), 1, 10, 0);
            state.phase(tracked, ACTION, new Phase(42, charge, "charge", 10, 85, true, "held"), 2, 25, 0);
            var refreshed = state.representativeFrame(tracked, 0);
            assertEquals(15, refreshed.elapsedTicks());
            assertEquals(60, refreshed.remainingTicks());

            state.phase(tracked, ACTION, new Phase(42, charge, "charge", 10, 26, false, "released"), 3, 26, 0);
            state.phase(tracked, ACTION, new Phase(42, release, "windup", 27, 30, true, "started"), 4, 27, 0);
            state.phase(tracked, ACTION, new Phase(42, charge, "charge", 10, 90, true, "held"), 5, 28, 0);
            state.phase(tracked, ACTION, new Phase(42, charge, "charge", 10, 26, false, "released"), 6, 28, 0);
            assertEquals(release, state.representativeFrame(tracked, 0).phase().kind());
            assertEquals(Status.INACTIVE, state.frame(tracked, ACTION, charge, 0).status());
        }
    }

    @Test void sharedParryPressCannotReviveReplacedGuardAndAxeUsesOnlyVerifiedHeldPhase() {
        var state = new CombatPresentationState();
        var tracked = state.subject(new Subject(1, new UUID(1, 1), 1), 1);
        String ordinary = "ux03_ordinary_parry", basic = "ux03_basic_parry", axe = "ux03_axe_defense";
        state.phase(tracked, ACTION, phase(31, ordinary, "guard", true), 1, 10, 0);
        state.phase(tracked, ACTION, phase(31, basic, "guard", true), 2, 10, 0);
        state.phase(tracked, ACTION, phase(31, ordinary, "guard", true), 3, 10, 0);
        state.phase(tracked, ACTION, phase(31, ordinary, "guard", false), 4, 10, 0);
        assertEquals(basic, state.representativeFrame(tracked, 0).phase().kind());
        assertEquals(Status.INACTIVE, state.frame(tracked, ACTION, ordinary, 0).status());

        state.phase(tracked, ACTION, phase(5, axe, "guard", true), 5, 10, 0);
        state.phase(tracked, ACTION, new Phase(5, axe, "held", 12, 22, true, "confirmed"), 6, 12, 0);
        state.phase(tracked, ACTION, phase(5, axe, "guard", true), 7, 13, 0);
        state.phase(tracked, ACTION, phase(31, basic, "confirm", true), 8, 13, 0);
        assertEquals("held", state.representativeFrame(tracked, 0).phase().phase());
        state.phase(tracked, ACTION, new Phase(5, axe, "held", 12, 14, false, "released"), 9, 14, 0);
        assertEquals(Status.UNKNOWN, state.representativeFrame(tracked, 0).status());
        assertEquals(Status.INACTIVE, state.frame(tracked, ACTION, axe, 0).status());
    }

    @Test void lateSwordSnapshotUsesVerifiedActiveAgeAndNeverRevivesItsWindup() {
        var state = new CombatPresentationState();
        var tracked = state.subject(new Subject(1, new UUID(1, 1), 1), 1);
        String sword = "ux03_sword_sweep";
        state.phase(tracked, ACTION, new Phase(7, sword, "active", 10, 16, true, "confirmed"), 1, 13, 0);
        state.phase(tracked, ACTION, new Phase(7, sword, "windup", 7, 10, true, "started"), 2, 14, 0);
        assertEquals("active", state.representativeFrame(tracked, 0).phase().phase());
        assertEquals(3, state.representativeFrame(tracked, 0).elapsedTicks());
        state.pulse(3, 16, 0);
        assertEquals(Status.INACTIVE, state.representativeFrame(tracked, 0).status());
        assertNull(state.representativeFrame(tracked, 0).lease());
    }

    @Test void actionDictionaryMatchesPublishedIdsAndPhasesAndHonorsPerActionRollback() {
        var expected = new HashSet<String>(Set.of("ux03_punch_charge:charge", "ux03_sword_sweep:windup",
                "ux03_sword_sweep:active", "ux03_basic_parry:guard", "ux03_basic_parry:confirm",
                "ux03_ordinary_parry:guard", "ux03_axe_defense:guard", "ux03_axe_defense:held"));
        for (String route : List.of("neutral", "forward", "left", "right", "back", "sprint", "half", "full")) {
            expected.add("ux03_punch_" + route + ":windup");
            expected.add("ux03_punch_" + route + ":recovery");
        }
        for (String direction : List.of("forward", "back", "left", "right", "forward_left", "forward_right", "back_left", "back_right")) {
            expected.add("ux03_b_step_" + direction + ":step");
            expected.add("ux03_b_step_" + direction + ":short_step");
        }
        var supported = new HashSet<String>();
        for (var action : RepresentativeAction.values()) {
            assertSame(action, RepresentativeAction.find(action.id()));
            assertTrue(action.enabled(true, true, List.of()));
            assertFalse(action.enabled(true, true, List.of(action.id())));
            assertFalse(action.enabled(false, true, List.of()));
            for (String phase : List.of("charge", "windup", "active", "recovery", "guard", "held", "confirm", "step", "short_step")) {
                if (action.phaseOrder(phase) >= 0) supported.add(action.id() + ":" + phase);
            }
        }
        assertEquals(expected, supported);
        assertTrue(RepresentativeAction.PUNCH_NEUTRAL.enabled(true, false, List.of()));
        assertFalse(RepresentativeAction.PUNCH_CHARGE.enabled(true, false, List.of()));
        assertNull(RepresentativeAction.find("ux03_sword_thrust"));
        assertNull(RepresentativeAction.find("ux03_sword_retreat"));
    }
}
