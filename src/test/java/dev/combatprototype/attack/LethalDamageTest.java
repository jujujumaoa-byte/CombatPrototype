package dev.combatprototype.attack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.combatprototype.attack.LethalDamage.Phase;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class LethalDamageTest {
    @Test void rescueBeforeTotemSkipsTotemAndFallback() {
        assertOrder(Phase.BEFORE_TOTEM, true, true, List.of("BEFORE_TOTEM"));
    }

    @Test void successfulNativeTotemSkipsFallback() {
        assertOrder(null, true, true, List.of("BEFORE_TOTEM", "totem"));
    }

    @Test void rescueAfterTotemFailureRunsInOrder() {
        assertOrder(Phase.AFTER_TOTEM_FAILURE, false, true, List.of("BEFORE_TOTEM", "totem", "AFTER_TOTEM_FAILURE"));
    }

    @Test void failedTotemAndRescueLeaveLethalDamageUnresolved() {
        assertOrder(null, false, false, List.of("BEFORE_TOTEM", "totem", "AFTER_TOTEM_FAILURE"));
    }

    private static void assertOrder(Phase rescueAt, boolean totemSucceeds, boolean expectedSaved, List<String> expectedOrder) {
        var calls = new ArrayList<String>();
        boolean saved = LethalDamage.adjudicate(() -> {
            calls.add("totem");
            return totemSucceeds;
        }, phase -> {
            calls.add(phase.name());
            return phase == rescueAt;
        });
        assertEquals(expectedOrder, calls);
        assertEquals(expectedSaved, saved);
    }
}
