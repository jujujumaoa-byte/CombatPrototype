package dev.combatprototype.defense;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BasicParryTimingTest {
    @Test
    void startupWindowAndFailureAreHalfOpenFromTheSameStart() {
        var timing = new BasicParryTiming();
        assertTrue(timing.open(100));
        assertTrue(timing.startup(100));
        assertTrue(timing.startup(101));
        assertFalse(timing.startup(102));
        assertTrue(timing.window(105));
        assertFalse(timing.open(105));
        assertFalse(timing.window(106));
        assertFalse(timing.succeed(106));
        assertEquals(14, timing.cooldownRemaining(106));
        assertTrue(timing.fail());
        assertEquals(1, timing.cooldownRemaining(119));
        assertEquals(0, timing.cooldownRemaining(120));
        assertTrue(timing.open(120));
    }

    @Test
    void successIsOneShotAndPhaseNeverAddsARecoveryCooldown() {
        var timing = new BasicParryTiming();
        assertTrue(timing.open(200));
        assertTrue(timing.succeed(205));
        assertFalse(timing.succeed(205));
        assertEquals(60, timing.phaseRemaining(205));
        assertFalse(timing.open(264));
        assertTrue(timing.phased(264));
        assertFalse(timing.phased(265));
        assertEquals(0, timing.cooldownRemaining(265));
        assertTrue(timing.open(265));
        assertTrue(timing.succeed(265));
        assertTrue(timing.cancelPhase(266));
        assertFalse(timing.phased(266));
        assertEquals(0, timing.cooldownRemaining(266));
    }
}
