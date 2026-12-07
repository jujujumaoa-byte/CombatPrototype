package dev.combatprototype.input;

import static dev.combatprototype.input.PhysicalInputSequence.Route.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PhysicalInputSequenceTest {
    @Test
    void onlyTheFirstRouteCanReserveAnInputId() {
        var sequence = new PhysicalInputSequence<String>();
        assertFalse(sequence.reserve(0));
        assertTrue(sequence.reserve(2));
        sequence.start(CHARGE, 2, "slot 0");
        assertFalse(sequence.reserve(2));
        assertFalse(sequence.reserve(1));
        assertFalse(sequence.release(DERIVED_ATTACK, 2));
        assertNull(sequence.cancel(PARRY, 2));
        assertTrue(sequence.reserve(3));
        sequence.start(PARRY, 3, "slot 0");
        assertTrue(sequence.isNewest(3));
    }

    @Test
    void chargeReleaseIsUniqueAndBufferedCancellationSurvivesAnotherRoute() {
        var sequence = new PhysicalInputSequence<String>();
        assertTrue(sequence.reserve(1));
        sequence.start(CHARGE, 1, "sword");
        assertTrue(sequence.release(CHARGE, 1));
        assertFalse(sequence.release(CHARGE, 1));
        assertTrue(sequence.matching(CHARGE, 1).released());
        assertTrue(sequence.reserve(2));
        sequence.start(PARRY, 2, "sword");
        assertNotNull(sequence.cancel(CHARGE, 1));
        assertNull(sequence.cancel(CHARGE, 1));
        assertFalse(sequence.reserve(1));
    }

    @Test
    void contextInvalidationDropsPendingEdgesButKeepsTheConnectionSequence() {
        var sequence = new PhysicalInputSequence<String>();
        assertTrue(sequence.reserve(1));
        sequence.start(CHARGE, 1, "old player");
        assertTrue(sequence.reserve(2));
        sequence.start(NATIVE_USE, 2, "new player");
        var canceled = new ArrayList<Long>();
        sequence.invalidate("old player"::equals, (route, press) -> canceled.add(press.token()));
        assertEquals(List.of(1L), canceled);
        assertFalse(sequence.release(CHARGE, 1));
        assertNotNull(sequence.matching(NATIVE_USE, 2));
        sequence.clear();
        assertNull(sequence.matching(NATIVE_USE, 2));
        assertFalse(sequence.reserve(2));
        assertTrue(sequence.reserve(3));
    }

    @Test
    void boundaryCancelsHeldAndReleasedInputsWithoutTouchingNewerPresses() {
        var sequence = new PhysicalInputSequence<String>();
        assertTrue(sequence.reserve(1));
        sequence.start(CHARGE, 1, "released but buffered");
        assertTrue(sequence.release(CHARGE, 1));
        assertTrue(sequence.reserve(2));
        sequence.start(DERIVED_SNEAK, 2, "held");
        assertTrue(sequence.reserve(4));
        sequence.start(PARRY, 4, "new context");

        var canceled = new ArrayList<Long>();
        sequence.invalidateThrough(3, (route, press) -> canceled.add(press.token()));
        sequence.invalidateThrough(3, (route, press) -> canceled.add(press.token()));
        assertEquals(List.of(1L, 2L), canceled);
        assertNull(sequence.matching(CHARGE, 1));
        assertFalse(sequence.release(DERIVED_SNEAK, 2));
        assertFalse(sequence.reserve(3));
        assertNotNull(sequence.matching(PARRY, 4));
        assertTrue(sequence.isNewest(4));
    }

    @Test
    void boundaryCanArriveBeforeAnOldPressWithoutBlockingTheNextPhysicalPress() {
        var sequence = new PhysicalInputSequence<String>();
        sequence.invalidateThrough(5, (route, press) -> fail("No press has arrived yet"));
        assertFalse(sequence.reserve(4));
        assertFalse(sequence.reserve(5));
        assertTrue(sequence.reserve(6));
        sequence.start(NATIVE_USE, 6, "reopened context");
        assertTrue(sequence.isNewest(6));
    }
}
