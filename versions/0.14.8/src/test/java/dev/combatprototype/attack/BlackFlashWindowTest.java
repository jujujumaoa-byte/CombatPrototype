package dev.combatprototype.attack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class BlackFlashWindowTest {
    @ParameterizedTest @CsvSource({"58,60,false", "59,60,false", "60,60,true", "61,60,true", "62,60,true", "63,60,true", "64,60,true", "65,60,false",
            "48,50,false", "49,50,false", "50,50,true", "51,50,true", "52,50,true", "53,50,true", "54,50,true", "55,50,false"})
    void exactInclusiveServerBoundaries(int elapsed, int threshold, boolean accepted) {
        assertEquals(accepted, BlackFlashWindow.contains(threshold, elapsed, 5));
    }
    @Test void badAndOverflowingTicksDoNotWrapIntoARewardWindow() {
        assertFalse(BlackFlashWindow.contains(-1, 60, 1));
        assertFalse(BlackFlashWindow.contains(Integer.MIN_VALUE, Integer.MAX_VALUE, 1));
        assertFalse(BlackFlashWindow.contains(60, 0, 1));
        assertFalse(BlackFlashWindow.contains(60, 60, -1));
        assertFalse(BlackFlashWindow.contains(60, 60, 0));
        assertTrue(BlackFlashWindow.contains(Integer.MAX_VALUE,Integer.MAX_VALUE,5));
    }
}
