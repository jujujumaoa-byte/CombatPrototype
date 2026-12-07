package dev.combatprototype.input;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class DoubleTapWindowTest {
    @Test void inclusiveTickWindowsKeepTheSixAndTwentyBoundaries() {
        assertTrue(DoubleTapWindow.containsTicks(300, 306, 6));
        assertFalse(DoubleTapWindow.containsTicks(300, 307, 6));
        assertTrue(DoubleTapWindow.containsTicks(300, 320, 20));
        assertFalse(DoubleTapWindow.containsTicks(300, 321, 20));
        assertFalse(DoubleTapWindow.containsTicks(300, 299, 20));
    }
    @ParameterizedTest @CsvSource({"0,true", "1,true", "249999999,true", "250000000,true", "250000001,false", "-1,false"})
    void exactRealTimeBoundaries(long delta, boolean expected) {
        assertEquals(expected, DoubleTapWindow.contains(100, 100 + delta, 250));
    }
    @Test void monotonicNanoCounterWrapIsNotMistakenForAStaleInput() {
        assertTrue(DoubleTapWindow.contains(Long.MAX_VALUE - 5, Long.MIN_VALUE + 4, 250));
        assertFalse(DoubleTapWindow.contains(0, 0, 0));
    }
}
