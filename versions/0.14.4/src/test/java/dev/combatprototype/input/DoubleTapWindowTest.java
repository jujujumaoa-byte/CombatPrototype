package dev.combatprototype.input;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class DoubleTapWindowTest {
    @ParameterizedTest @CsvSource({"0,true", "300000000,true", "999999999,true", "1000000000,true", "1000000001,false", "-1,false"})
    void exactRealTimeBoundaries(long delta, boolean expected) {
        assertEquals(expected, DoubleTapWindow.containsDerived(100, 100 + delta));
    }
    @Test void monotonicNanoCounterWrapIsNotMistakenForAStaleInput() {
        assertTrue(DoubleTapWindow.containsDerived(Long.MAX_VALUE - 5, Long.MIN_VALUE + 4));
    }
}
