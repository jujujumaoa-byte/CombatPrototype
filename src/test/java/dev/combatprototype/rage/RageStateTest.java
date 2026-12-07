package dev.combatprototype.rage;

import static org.junit.jupiter.api.Assertions.*;

import dev.combatprototype.rage.MonsterRage.Move;
import dev.combatprototype.rage.MonsterRage.PressureGate;
import dev.combatprototype.rage.MonsterRage.Tier;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RageStateTest {
    private static final UUID FIRST = new UUID(0, 1);
    private static final UUID SECOND = new UUID(0, 2);
    private static final double EPSILON = 1e-9;

    @Test
    void interpolatesEveryStaggerSegmentAndRoundsOnlyAfterHeavyScaling() {
        double[] ratios = {0, 0.125, 0.25, 0.375, 0.50, 0.625, 0.75, 0.825, 0.90, 0.95, 1};
        double[] factors = {1, 1, 1, 0.9, 0.8, 0.65, 0.5, 0.375, 0.25, 0.125, 0};
        for (int index = 0; index < ratios.length; index++) {
            assertEquals(factors[index], RageState.staggerFactor(ratios[index]), EPSILON);
        }
        assertArrayEquals(new int[]{120, 100, 85, 70}, new int[]{Tier.LIGHT.cap(), Tier.ORDINARY.cap(), Tier.ELITE.cap(), Tier.HEAVY.cap()});
        var heavy = new RageState(Tier.HEAVY, 0);
        assertEquals(6, heavy.ordinaryTicks(10));
        press(heavy, FIRST, Move.SPRINT_FIST, 0);
        assertEquals(5, heavy.ordinaryTicks(10));
        assertEquals(1, heavy.ordinaryTicks(3));
        var ordinary = new RageState(Tier.ORDINARY, 0);
        press(ordinary, FIRST, Move.NEUTRAL_FIST, 0);
        press(ordinary, FIRST, Move.NEUTRAL_FIST, 1);
        assertEquals(8, ordinary.ordinaryTicks(10));
        assertEquals(0, ordinary.ordinaryTicks(-1));
    }

    @Test
    void repeatsRiseThroughSixThenStayAtDoubleAndSwitchWithoutClearingRage() {
        var state = new RageState(Tier.LIGHT, 0);
        double[] multipliers = {1, 1.2, 1.4, 1.6, 1.8, 2, 2};
        for (int index = 0; index < multipliers.length; index++) {
            assertEquals(multipliers[index], press(state, FIRST, Move.BACK_FIST, index).multiplier(), EPSILON);
        }
        assertEquals(110, state.rage(), EPSILON);
        assertEquals(1, press(state, FIRST, Move.SWORD_RETREAT, 7).multiplier(), EPSILON);
        assertEquals(120, state.rage(), EPSILON);
        assertEquals(1, press(state, FIRST, Move.BACK_FIST, 8).multiplier(), EPSILON);
    }

    @Test
    void twoPlayersShareBalanceButCannotResetOrMultiplyEachOthersStreaks() {
        var state = new RageState(Tier.LIGHT, 10);
        assertEquals(1, press(state, FIRST, Move.SIDE_FIST, 10).multiplier(), EPSILON);
        assertEquals(1, press(state, SECOND, Move.SIDE_FIST, 11).multiplier(), EPSILON);
        assertEquals(1.2, press(state, FIRST, Move.SIDE_FIST, 12).multiplier(), EPSILON);
        assertEquals(1, press(state, SECOND, Move.BACK_FIST, 13).multiplier(), EPSILON);
        assertEquals(1.4, press(state, FIRST, Move.SIDE_FIST, 14).multiplier(), EPSILON);
        assertEquals(102, state.rage(), EPSILON);
        assertEquals(2, state.repeatingPlayers());
    }

    @Test
    void partialAndFullChargeUseOneRepeatCategory() {
        var state = new RageState(Tier.LIGHT, 0);
        assertEquals(1, state.press(FIRST, Move.FULL_CHARGED_FIST, 20, 0).multiplier(), EPSILON);
        assertEquals(1.2, press(state, FIRST, Move.FULL_CHARGED_FIST, 1).multiplier(), EPSILON);
        assertEquals(74, state.rage(), EPSILON);
        assertTrue(Move.FULL_CHARGED_FIST.lightFist(20));
        assertFalse(Move.FULL_CHARGED_FIST.lightFist(45));
        assertFalse(Move.SPRINT_FIST.lightFist(35));
    }

    @Test
    void decaysExactlyAfterSixtyTicksAndExpiresRepeatAtTwoHundredWithoutResettingBalance() {
        var state = fullLight(0);
        state.advance(60);
        assertEquals(120, state.rage(), EPSILON);
        state.advance(61);
        state.advance(61);
        assertEquals(119.5, state.rage(), EPSILON);
        state.advance(199);
        assertEquals(50.5, state.rage(), EPSILON);
        assertEquals(1, state.repeatingPlayers());
        state.advance(200);
        assertEquals(50, state.rage(), EPSILON);
        assertEquals(0, state.repeatingPlayers());
        assertEquals(1, press(state, FIRST, Move.FULL_CHARGED_FIST, 200).multiplier(), EPSILON);
        assertEquals(95, state.rage(), EPSILON);
        state.advance(450);
        assertTrue(state.idle());
    }

    @Test
    void aFullEdgeDoesNotAutoLockAndCanReemitOnlyAfterDroppingBelowCap() {
        var state = new RageState(Tier.HEAVY, 0);
        assertFalse(press(state, FIRST, Move.SPRINT_FIST, 0).fullEdge());
        assertTrue(press(state, FIRST, Move.SPRINT_FIST, 1).fullEdge());
        assertEquals(70, state.rage(), EPSILON);
        assertEquals(0, state.ordinaryTicks(100));
        assertEquals(PressureGate.OPEN, state.gate());
        assertFalse(press(state, SECOND, Move.NEUTRAL_FIST, 5).fullEdge());
        state.advance(66);
        assertEquals(69.5, state.rage(), EPSILON);
        assertTrue(press(state, SECOND, Move.NEUTRAL_FIST, 66).fullEdge());
    }

    @Test
    void warningBlocksCreditAndStaggerPausesDecayButNotRepeatExpiryAndInterruptSetsFortyPercent() {
        var state = fullLight(0);
        state.setGate(PressureGate.WARNING_LOCK, 10);
        assertNull(press(state, SECOND, Move.NEUTRAL_FIST, 50));
        assertEquals(0, state.ordinaryTicks(10));
        state.advance(200);
        assertEquals(120, state.rage(), EPSILON);
        assertEquals(0, state.repeatingPlayers());
        assertEquals(0, state.lastPressureTick());
        assertTrue(state.interrupt(200));
        assertFalse(state.interrupt(201));
        assertEquals(48, state.rage(), EPSILON);
        assertEquals(PressureGate.OPEN, state.gate());
        state.advance(250);
        assertEquals(48, state.rage(), EPSILON);
        state.advance(251);
        assertEquals(47.5, state.rage(), EPSILON);
    }

    @Test
    void revoltAtomicallyResetsAndEntersArmorThenCounterbreakReopensWithoutClearingStreak() {
        var state = fullLight(0);
        assertFalse(state.revolt(1));
        assertFalse(state.counterbreak(1));
        state.setGate(PressureGate.WARNING_LOCK, 1);
        assertTrue(state.revolt(2));
        assertEquals(0, state.rage(), EPSILON);
        assertEquals(PressureGate.SUPERARMOR, state.gate());
        assertFalse(state.interrupt(3));
        assertNull(press(state, FIRST, Move.FULL_CHARGED_FIST, 3));
        assertEquals(0, state.ordinaryTicks(10));
        assertTrue(state.counterbreak(4));
        assertEquals(0, state.rage(), EPSILON);
        assertEquals(PressureGate.OPEN, state.gate());
        assertEquals(1.6, press(state, FIRST, Move.FULL_CHARGED_FIST, 5).multiplier(), EPSILON);
    }

    private static RageState fullLight(long tick) {
        var state = new RageState(Tier.LIGHT, tick);
        for (int index = 0; index < 3; index++) press(state, FIRST, Move.FULL_CHARGED_FIST, tick);
        return state;
    }

    private static RageState.Credit press(RageState state, UUID player, Move move, long tick) {
        return state.press(player, move, move.baseRage(), tick);
    }
}
