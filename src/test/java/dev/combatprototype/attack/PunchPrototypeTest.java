package dev.combatprototype.attack;

import static dev.combatprototype.attack.PunchPrototype.*;
import static dev.combatprototype.attack.PunchPrototype.Stage.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.combatprototype.network.CombatPresentationSync.ActionPhase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PunchPrototypeTest {
    @ParameterizedTest
    @CsvSource({"0,false,neutral,103,108", "1,false,forward,104,110", "4,false,left,103,109",
            "8,false,right,103,109", "2,true,back,103,109", "1,true,sprint,106,116"})
    void basePunchPhasesUseTheAcceptedRouteAndExactCycle(int keys, boolean sprinting, String route, int strike, int end) {
        var timing = new Timing(select(keys, sprinting), false);
        String actionId = "ux03_punch_" + route;
        var windup = AttackWindup.prototypeWindup(23, 100, timing, null);
        assertEquals(new ActionPhase(23, actionId, "windup", 100, strike), windup);
        assertFalse(timing.beginStrike(strike - 101));
        assertTrue(timing.beginStrike(strike - 100));
        assertEquals(new ActionPhase(23, actionId, "recovery", strike, end),
                AttackWindup.prototypeRecovery(windup, strike, 100 + timing.cycle));
        assertNull(AttackWindup.prototypeRecovery(windup, end, 100 + timing.cycle));
    }

    @ParameterizedTest
    @CsvSource({"49.99,half", "50,full"})
    void chargedReleaseUsesTheConfirmedTierAndOneSharedCycle(double confirmedTicks, String tier) {
        var timing = new Timing(new Selection(CHARGED, 0, 0), false);
        var windup = AttackWindup.prototypeWindup(24, 200, timing, charge(confirmedTicks));
        assertEquals(new ActionPhase(24, "ux03_punch_" + tier, "windup", 200, 204), windup);
        assertTrue(timing.committed(3));
        assertTrue(timing.beginStrike(4));
        assertEquals(new ActionPhase(24, "ux03_punch_" + tier, "recovery", 204, 214),
                AttackWindup.prototypeRecovery(windup, 204, 200 + timing.cycle));
    }

    @Test
    void earlyRedirectFromBackPreservesTheOwnerAndUpdatesTheDeadlineOnce() {
        var timing = new Timing(select(BACK_KEY, false), false);
        assertEquals(new ActionPhase(25, "ux03_punch_back", "windup", 300, 303),
                AttackWindup.prototypeWindup(25, 300, timing, null));
        assertFalse(timing.redirect(0, select(FORWARD_KEY, false)));
        assertTrue(timing.redirect(1, select(FORWARD_KEY, false)));
        assertEquals(new ActionPhase(25, "ux03_punch_forward", "windup", 300, 304),
                AttackWindup.prototypeWindup(25, 300, timing, null));
        assertFalse(timing.redirect(2, select(LEFT_KEY, false)));
        assertFalse(timing.beginStrike(timing.startup - 1));
        assertTrue(timing.beginStrike(timing.startup));
        assertFalse(timing.confirmed());
    }

    @Test
    void swordTapUsesItsOwnCycleAndTheDeliveredReleaseSweepUsesItsSweepDuration() {
        var tap = new Timing(null, false);
        var windup = AttackWindup.prototypeWindup(26, 400, tap, null);
        assertEquals(new ActionPhase(26, "ux03_sword_sweep", "windup", 400, 406), windup);
        assertEquals(new ActionPhase(26, "ux03_sword_sweep", "recovery", 406, 412),
                AttackWindup.prototypeRecovery(windup, 406, 400 + tap.cycle));

        var release = new Timing(null, true);
        assertEquals(new ActionPhase(27, "ux03_sword_sweep", "windup", 420, 426),
                AttackWindup.prototypeWindup(27, 420, release, null));
        assertEquals(new ActionPhase(27, "ux03_sword_sweep", "active", 426, 428),
                SwordSlashHandler.activePresentation(27, 426, 2));
    }

    @Test
    void lightPunchHasOneActiveTickAndResolvesOnlyOnce() {
        var timing = lightPunch();
        assertEquals(STARTUP, timing.stage(0));
        assertEquals(STARTUP, timing.stage(2));
        assertFalse(timing.committed(2));
        assertFalse(timing.beginStrike(2));
        assertEquals(ACTIVE, timing.stage(3));
        assertTrue(timing.beginStrike(3));
        assertTrue(timing.committed(3));
        assertFalse(timing.cancel(3));
        assertFalse(timing.beginStrike(3));
        timing.endStrike();
        assertEquals(ACTIVE, timing.stage(3));
        assertFalse(timing.cancel(3));
        assertFalse(timing.beginStrike(4));
        assertEquals(RECOVERY, timing.stage(4));
        assertEquals(RECOVERY, timing.stage(5));
        assertEquals(HARD_RECOVERY, timing.stage(6));
        assertEquals(HARD_RECOVERY, timing.stage(7));
        assertEquals(LINK, timing.stage(8));
    }

    @Test
    void heavyPunchCommitsOnTheTickBeforeActive() {
        var sprint = new Timing(select(FORWARD_KEY, true), false);
        var charged = new Timing(new Selection(CHARGED, 0, 0), false);
        for (var timing : new Timing[] { sprint, charged }) {
            assertTrue(timing.heavy());
            assertEquals(STARTUP, timing.stage(timing.startup - 2));
            assertFalse(timing.redirect(1, select(LEFT_KEY, false)));
            assertEquals(COMMITTED, timing.stage(timing.startup - 1));
            assertTrue(timing.committed(timing.startup - 1));
            assertFalse(timing.cancel(timing.startup - 1));
            assertFalse(timing.beginStrike(timing.startup - 1));
            assertEquals(ACTIVE, timing.stage(timing.startup));
            assertFalse(timing.cancel(timing.startup));
        }
    }

    @Test
    void startupCancelSuppressesStrikeButStillPaysTheFullCycle() {
        var timing = lightPunch();
        assertTrue(timing.cancel(2));
        assertTrue(timing.canceled());
        assertEquals(HARD_RECOVERY, timing.stage(2));
        assertFalse(timing.redirect(2, select(LEFT_KEY, false)));
        assertFalse(timing.beginStrike(3));
        timing.confirm(true);
        assertFalse(timing.confirmed());
        assertFalse(timing.cancel(7));
        assertEquals(8, timing.link());
        assertEquals(LINK, timing.stage(8));
    }

    @Test
    void earlyAndLateRecoveryAllowDefenseWithoutSkippingTheCycle() {
        var early = lightPunch();
        assertTrue(early.beginStrike(3));
        early.confirm(true);
        early.endStrike();
        assertEquals(RECOVERY, early.stage(4));
        assertTrue(early.cancel(4));
        assertEquals(HARD_RECOVERY, early.stage(6));
        assertEquals(8, early.link());

        var late = lightPunch();
        assertTrue(late.beginStrike(3));
        late.endStrike();
        assertEquals(HARD_RECOVERY, late.stage(7));
        assertTrue(late.cancel(7));
        assertEquals(HARD_RECOVERY, late.stage(7));
        assertEquals(LINK, late.stage(8));
    }

    @Test
    void onlyEffectiveStrikesAdvanceLinkByTheMoveAllowance() {
        for (int keys : new int[] { 0, FORWARD_KEY }) {
            var selection = select(keys, keys == FORWARD_KEY);
            var timing = new Timing(selection, false);
            int cycle = selection.move().cycle();
            int expectedLink = cycle - (timing.heavy() ? 1 : 2);
            timing.confirm(true);
            assertEquals(cycle, timing.link());
            assertTrue(timing.beginStrike(timing.startup));
            timing.confirm(false);
            assertFalse(timing.confirmed());
            assertEquals(cycle, timing.link());
            timing.confirm(true);
            timing.confirm(false);
            timing.endStrike();
            assertTrue(timing.confirmed());
            assertEquals(expectedLink, timing.link());
            assertEquals(selection.move().minimumCycle(), timing.link());
            assertNotEquals(LINK, timing.stage(expectedLink - 1));
            assertEquals(LINK, timing.stage(expectedLink));
        }
    }

    @Test
    void firstLegalLightRedirectPreservesTheOriginalStartupAndMinimumCycle() {
        var original = select(FORWARD_KEY, false);
        var timing = new Timing(original, false);
        var neutral = select(0, false);
        assertFalse(timing.redirect(0, neutral));
        assertFalse(timing.redirect(1, original));
        assertFalse(timing.redirect(1, select(FORWARD_KEY, true)));
        assertTrue(timing.redirect(1, neutral));
        assertEquals(neutral, timing.selection);
        assertFalse(timing.redirect(2, select(LEFT_KEY, false)));
        assertEquals(FORWARD.startup, timing.startup);
        assertEquals(FORWARD.cycle(), timing.cycle);
        assertFalse(timing.beginStrike(NEUTRAL.startup));
        assertTrue(timing.beginStrike(FORWARD.startup));
        timing.confirm(true);
        timing.endStrike();
        assertEquals(FORWARD.minimumCycle(), timing.link());
    }

    @Test
    void secondTickIsTheLastRedirectOpportunityAndNewRouteCanRequireMoreTime() {
        var forward = select(FORWARD_KEY, false);
        assertFalse(lightPunch().redirect(3, forward));
        var timing = lightPunch();
        assertTrue(timing.redirect(2, forward));
        assertEquals(FORWARD.startup, timing.startup);
        assertEquals(FORWARD.cycle(), timing.cycle);
        assertTrue(timing.beginStrike(FORWARD.startup));
        timing.confirm(true);
        timing.endStrike();
        assertEquals(FORWARD.minimumCycle(), timing.link());
    }

    @Test
    void bufferHoldsOneIntentThroughItsFourthTickWithoutReplacementOrExtension() {
        var buffer = new InputBuffer<Integer>();
        assertTrue(buffer.offer(101, 20));
        assertFalse(buffer.offer(102, 21));
        assertEquals(101, buffer.peek(24));
        assertFalse(buffer.offer(103, 24));
        assertNull(buffer.peek(25));
        assertTrue(buffer.offer(104, 25));
        assertEquals(104, buffer.peek(25));
    }

    @Test
    void bufferDiscardsOnlyTheMatchingIntentAndClearsOnConsumption() {
        var buffer = new InputBuffer<Integer>();
        assertTrue(buffer.offer(101, 20));
        buffer.discardIf(intent -> intent == 102);
        assertEquals(101, buffer.peek(21));
        buffer.discardIf(intent -> intent == 101);
        assertNull(buffer.peek(21));
        assertTrue(buffer.offer(102, 21));
        buffer.clear();
        assertNull(buffer.peek(21));
    }

    @Test
    void effectiveDirectionSelectsSixRoutesAndRequiresForwardInputForSprint() {
        assertEquals(NEUTRAL, select(0, false).move());
        assertEquals(FORWARD, select(FORWARD_KEY, false).move());
        assertEquals(LEFT, select(LEFT_KEY, false).move());
        assertEquals(RIGHT, select(RIGHT_KEY, false).move());
        assertEquals(BACK, select(BACK_KEY, true).move());
        assertEquals(SPRINT, select(FORWARD_KEY, true).move());
        assertEquals(NEUTRAL, select(FORWARD_KEY | BACK_KEY, true).move());
        assertEquals(FORWARD, select(FORWARD_KEY | LEFT_KEY | RIGHT_KEY, false).move());
    }

    @Test
    void diagonalStepsFollowTheDraftPriorityAndAirborneStepsAreHalved() {
        var side = select(FORWARD_KEY | LEFT_KEY, true);
        assertEquals(LEFT, side.move());
        assertTrue(side.forward() > 0);
        assertTrue(side.left() > 0);
        assertEquals(0.8, Math.hypot(side.forward(), side.left()), 1e-12);
        var retreat = select(BACK_KEY | RIGHT_KEY, true);
        assertEquals(BACK, retreat.move());
        assertTrue(retreat.forward() < 0);
        assertTrue(retreat.left() < 0);
        assertEquals(0.8, Math.hypot(retreat.forward(), retreat.left()), 1e-12);
        assertEquals(1.0, side.stepScale(true, true));
        assertEquals(0.5, side.stepScale(true, false));
        assertEquals(0.5, side.stepScale(false, true));
        assertEquals(0.5, side.stepScale(false, false));
    }

    @Test
    void tapThresholdAndMonotonicHoldSkewHaveExactBoundaries() {
        long skew = 150_000_000L;
        assertFalse(isLong(verifiedHold(TAP_NANOS - 1, TAP_NANOS)));
        assertFalse(isLong(verifiedHold(TAP_NANOS, TAP_NANOS + skew)));
        assertTrue(isLong(verifiedHold(TAP_NANOS + 1, TAP_NANOS + 1 - skew)));
        assertEquals(-1, verifiedHold(TAP_NANOS + 1, TAP_NANOS - skew));
        assertEquals(-1, verifiedHold(TAP_NANOS, TAP_NANOS + skew + 1));
        assertEquals(-1, verifiedHold(Long.MIN_VALUE, Long.MAX_VALUE));
        assertEquals(-1, verifiedHold(Long.MAX_VALUE, 0));
        assertEquals(-1, verifiedHold(0, Long.MAX_VALUE));
        assertEquals(Long.MAX_VALUE, verifiedHold(Long.MAX_VALUE, Long.MAX_VALUE - skew));
    }

    @Test
    void chargeCurveMatchesTheTapEdgeMidpointAndFullCharge() {
        long midpoint = 1_500_000_000L;
        long full = 2_500_000_000L;
        var tapEdge = charge(confirmedChargeTicks(10, TAP_NANOS, TAP_NANOS));
        assertEquals(3f, tapEdge.damage());
        assertEquals(25, tapEdge.score());
        assertEquals(20, tapEdge.rage());
        assertFalse(tapEdge.full());
        var partial = charge(confirmedChargeTicks(30, midpoint, midpoint));
        assertEquals(4.75f, partial.damage());
        assertEquals(33.75, partial.score());
        assertEquals(26.25, partial.rage());
        assertFalse(partial.full());
        var charged = charge(confirmedChargeTicks(50, full, full));
        assertEquals(10f, charged.damage());
        assertEquals(60, charged.score());
        assertEquals(45, charged.rage());
        assertTrue(charged.full());
    }

    @Test
    void fullChargeRequiresBothMonotonicClocksAndFiftyServerTicks() {
        long full = 2_500_000_000L;
        assertEquals(49, confirmedChargeTicks(49, full, full));
        assertFalse(charge(confirmedChargeTicks(49, full, full)).full());
        assertFalse(charge(confirmedChargeTicks(50, full - 1, full)).full());
        assertFalse(charge(confirmedChargeTicks(50, full, full - 1)).full());
        assertEquals(30, confirmedChargeTicks(60, 1_500_000_000L, 1_500_000_000L));
        assertEquals(0, confirmedChargeTicks(50, full, 0));
    }

    private static Timing lightPunch() {
        return new Timing(select(0, false), false);
    }
}
