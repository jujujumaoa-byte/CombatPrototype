package dev.combatprototype.rating;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static dev.combatprototype.rating.RatingLedger.Outcome.*;
import static dev.combatprototype.rating.RatingRules.*;
import static org.junit.jupiter.api.Assertions.*;

class RatingLedgerTest {
    private static final UUID TARGET = new UUID(0, 1);

    @Test void selectedBasesAndExactAttackMath() {
        assertArrayEquals(new int[]{25, 35, 30, 20, 45, 60, 30, 35, 20},
                Arrays.stream(Move.values()).mapToInt(move -> move.base).toArray());
        assertEquals(81, attackGain(35, 0, true, 4, 30, false));
        assertEquals(131, attackGain(35, 0, true, 10, 300, true));
        assertEquals(53, attackGain(35, 0, false, 4, 1, false));
        assertArrayEquals(new int[]{40, 52, 56, 60, 60},
                Arrays.stream(new int[]{1, 2, 3, 4, 10}).map(targets -> attackGain(40, 0, false, targets, 1, false)).toArray());
        assertEquals(45, attackGain(35, 1, true, 1, 1, false));
        assertEquals(30, attackGain(35, 2, true, 1, 1, false));
        assertEquals(21, attackGain(35, 6, true, 1, 1, false));
    }

    @Test void distinctTargetsAndPhasesOnlySettleOneAttackAndBoost() {
        var ledger = new RatingLedger();
        assertEquals(PENDING, ledger.beginAttack(1, Move.FORWARD_FIST, 35, true, false).outcome());
        assertEquals(DUPLICATE_OR_STALE, ledger.beginAttack(1, Move.FORWARD_FIST, 35, true, false).outcome());
        assertEquals(NO_EFFECTIVE_CONTACT, ledger.contact(2, 1, TARGET, 0, false, false).outcome());
        assertEquals(DUPLICATE_OR_STALE, ledger.contact(2, 1, TARGET, 0, true, false).outcome());
        assertEquals(PENDING, ledger.contact(2, 1, TARGET, 1, true, false).outcome());
        var replay = ledger.contact(2, 1, TARGET, 1, true, false);
        assertEquals(DUPLICATE_OR_STALE, replay.outcome());
        assertEquals(0, replay.deltaUnits());
        assertEquals(PENDING, ledger.contact(2, 1, TARGET, 2, true, false).outcome());
        ledger.contact(3, 1, new UUID(0, 2), 0, true, false);
        assertEquals(96, ledger.finishAttack(1).delta());
        assertEquals(NO_OPEN_ATTACK, ledger.finishAttack(1).outcome());
        assertEquals(NO_OPEN_ATTACK, ledger.contact(3, 1, TARGET, 3, true, false).outcome());
        assertEquals(DUPLICATE_OR_STALE, ledger.beginAttack(1, Move.FORWARD_FIST, 35, true, false).outcome());
    }

    @Test void sixMoveHistoryIsSharedAndHasSixtyPercentFloor() {
        var ledger = new RatingLedger();
        for (int id = 1; id <= 8; id++) {
            double expected = switch (id) { case 1, 2 -> 30; case 3 -> 26; case 4 -> 18; default -> 19; };
            assertEquals(expected, attack(ledger, id, id, Move.SIDE_FIST, true).delta());
        }
        assertEquals(47, attack(ledger, 9, 9, Move.SWORD_SWEEP, true).delta());
        assertEquals(20, attack(ledger, 10, 10, Move.SIDE_FIST, true).delta());
        for (int id = 11; id <= 16; id++) attack(ledger, id, id, Move.BACK_FIST, true);
        assertEquals(50, attack(ledger, 17, 17, Move.SIDE_FIST, true).delta());
    }

    @Test void defensePreservesLongComboAndNoRateCapApplies() {
        var ledger = new RatingLedger();
        double awarded = 0;
        for (int id = 1; id <= 31; id++) {
            if (id == 30) assertEquals(ACCEPTED, ledger.defense(0, 1, false, false).outcome());
            var result = attack(ledger, 0, id, Move.BACK_FIST, true);
            if (id == 29) assertEquals(14, result.delta());
            if (id >= 30) assertEquals(14, result.delta());
            awarded += result.delta();
        }
        assertTrue(awarded > 100);
        assertArrayEquals(new int[]{100, 105, 105, 110, 110, 115, 115, 120, 120},
                Arrays.stream(new int[]{4, 5, 9, 10, 19, 20, 29, 30, 1000})
                        .map(combo -> attackGain(100, 0, false, 1, combo, false)).toArray());
    }

    @Test void damageWindowIsGlobalFixedAndConsumesOnlyRealLoss() {
        var ledger = new RatingLedger(500);
        assertEquals(NO_HOSTILE_HEALTH_LOSS, ledger.damage(0, 1, true, 0, 20).outcome());
        assertEquals(NO_HOSTILE_HEALTH_LOSS, ledger.damage(0, 2, false, 20, 20).outcome());
        assertEquals(-30, ledger.damage(1, 3, true, 1, 20).delta());
        assertEquals(-30, ledger.damage(2, 4, true, 3, 20).delta());
        assertEquals(-40, ledger.damage(20, 5, true, 6, 20).delta());
        assertEquals(400, ledger.score());
        assertEquals(DUPLICATE_OR_STALE, ledger.damage(20, 5, true, 8, 20).outcome());
        assertEquals(DAMAGE_WINDOW_COVERED, ledger.damage(20, 6, true, 3, 20).outcome());
        assertEquals(-30, ledger.damage(21, 7, true, 1, 20).delta());
        assertEquals(-30, ledger.damage(22, 8, true, 3, 20).delta());
        assertEquals(-90, ledger.damage(40, 9, true, 6.01, 20).delta());
        assertEquals(250, ledger.score());
    }

    @Test void graceTracksEffectiveBehaviorAndPausesDoNotRetroactivelyDecay() {
        var ledger = new RatingLedger(300);
        attack(ledger, 20, 1, Move.NEUTRAL_FIST, true);
        attack(ledger, 79, 2, Move.NEUTRAL_FIST, false);
        ledger.beginAttack(3, Move.NEUTRAL_FIST, 25, false, true);
        assertEquals(ADVANCED_TRANSACTION, ledger.contact(80, 3, TARGET, 0, true, false).outcome());
        assertEquals(ADVANCED_TRANSACTION, ledger.finishAttack(3).outcome());
        assertEquals(GRACE, ledger.endTick(80, false).outcome());
        assertEquals(PAUSED, ledger.endTick(81, true).outcome());
        assertEquals(-0.25, ledger.endTick(82, false).delta());
        assertEquals(DUPLICATE_OR_STALE, ledger.endTick(82, false).outcome());
        for (int tick = 83; tick <= 101; tick++) ledger.endTick(tick, false);
        assertEquals(320, ledger.score());
        assertArrayEquals(new int[]{3, 5, 8, 11, 15, 19, 0},
                Arrays.stream(new int[]{249, 250, 500, 750, 1000, 1200, 1500}).map(RatingRules::decayPerSecond).toArray());
    }

    @Test void twentyDecayTicksApplyExactRatesInEveryBand() {
        int[] starts = {100, 350, 600, 850, 1100, 1300, 1500};
        int[] rates = {3, 5, 8, 11, 15, 19, 0};
        for (int index = 0; index < starts.length; index++) {
            int start = starts[index];
            int rate = rates[index];
            String band = "starting score " + start;
            var ledger = new RatingLedger(start);
            assertEquals(rate == 0 ? AT_LIMIT : GRACE, ledger.endTick(60, false).outcome(), band);
            for (int tick = 61; tick <= 80; tick++) {
                var change = ledger.endTick(tick, false);
                assertEquals(rate == 0 ? AT_LIMIT : DECAY, change.outcome(), band);
                assertEquals(-rate * UNITS_PER_POINT / 20, change.deltaUnits(), band);
            }
            assertEquals(start - rate, ledger.score(), band);
        }
    }

    @Test void clampsScoreAndSessionClearDoesNotReopenOldIds() {
        var ledger = new RatingLedger(1499);
        assertEquals(1, attack(ledger, 0, 1, Move.CHARGED_FIST, true).delta());
        assertEquals(AT_LIMIT, ledger.endTick(1000, false).outcome());
        assertEquals(1500, ledger.score());
        assertEquals(0, ledger.clear().balance());
        assertEquals(AT_LIMIT, ledger.damage(1001, 1, true, 20, 20).outcome());
        assertEquals(DUPLICATE_OR_STALE, ledger.beginAttack(1, Move.CHARGED_FIST, 60, false, false).outcome());
        assertEquals(25, attack(ledger, 1001, 2, Move.NEUTRAL_FIST, true).delta());
        assertEquals(-25, ledger.damage(1002, 2, true, 20, 20).delta());
    }

    @Test void basicParryAndTicket06InputAreSeparateFromAttackMultipliers() {
        int[] starts = {0, 350, 400, 499};
        int[] finishes = {500, 500, 550, 649};
        for (int index = 0; index < starts.length; index++) {
            var ledger = new RatingLedger(starts[index]);
            assertEquals(finishes[index], ledger.defense(0, 1, true, false).balance());
        }
        var ledger = new RatingLedger(730);
        assertEquals(730, ledger.defense(0, 1, true, true).balance());
        assertEquals(1.875, ledger.redeemDodge(1, 1, 1, true, false).delta());
        assertEquals(ALREADY_REDEEMED, ledger.redeemDodge(1, 2, 1, true, false).outcome());
        assertEquals(ADVANCED_TRANSACTION, ledger.redeemDodge(2, 3, 200, true, true).outcome());
        assertEquals(300, ledger.redeemDodge(2, 4, 200, false, false).delta());
        assertEquals(375, ledger.redeemDodge(3, 5, 200, true, false).delta());
    }

    @Test void normalDodgeUpgradesOnceUsingTheFirstIntervalAfterReset() {
        var ledger = new RatingLedger();
        assertEquals(36, ledger.redeemDodge(10, 1, 24, false, false).delta());
        var upgrade = ledger.redeemDodge(10, 2, 0, true, false);
        assertEquals(ACCEPTED, upgrade.outcome());
        assertEquals(9, upgrade.delta());
        assertEquals(ALREADY_REDEEMED, ledger.redeemDodge(10, 3, 200, true, false).outcome());
        assertEquals(45, ledger.score());
    }

    @Test void extremeDodgeDoesNotRedeemAnotherIntervalInTheSameTick() {
        var ledger = new RatingLedger();
        assertEquals(45, ledger.redeemDodge(10, 1, 24, true, false).delta());
        assertEquals(ALREADY_REDEEMED, ledger.redeemDodge(10, 2, 200, false, false).outcome());
        assertEquals(45, ledger.score());
    }

    @Test void dodgeUpgradeRejectsReplaysInvalidEventsAndCrossTickPrincipal() {
        var ledger = new RatingLedger();
        assertEquals(36, ledger.redeemDodge(10, 1, 24, false, false).delta());
        assertEquals(DUPLICATE_OR_STALE, ledger.redeemDodge(10, 1, 0, true, false).outcome());
        assertEquals(INELIGIBLE, ledger.redeemDodge(10, 2, -1, true, false).outcome());
        assertEquals(DUPLICATE_OR_STALE, ledger.redeemDodge(10, 2, 0, true, false).outcome());
        assertEquals(ADVANCED_TRANSACTION, ledger.redeemDodge(10, 3, 0, true, true).outcome());
        assertEquals(DUPLICATE_OR_STALE, ledger.redeemDodge(10, 3, 0, true, false).outcome());
        assertEquals(36, ledger.score());
        assertEquals(0, ledger.redeemDodge(11, 4, 0, true, false).delta());
        assertEquals(DUPLICATE_OR_STALE, ledger.redeemDodge(10, 5, 24, true, false).outcome());
        assertEquals(36, ledger.score());
        assertEquals(12, ledger.redeemDodge(12, 6, 8, false, false).delta());
    }

    @Test void simulatorAreaSamplesStartFreshAndBoostAddsOnlyFifty() {
        String trace = simulatorTrace("area", 110);
        var begins = trace.lines().filter(line -> line.contains(",fresh_begin/")).toList();
        var finishes = trace.lines().filter(line -> line.contains(",finish/")).toList();
        int[] targets = {1, 2, 3, 4, 10, 10};
        int[] gains = {40, 52, 56, 60, 60, 110};
        assertEquals(targets.length, begins.size());
        assertEquals(targets.length, finishes.size());
        for (int index = 0; index < targets.length; index++) {
            int sample = index + 1;
            String prefix = "area," + sample * 20 + ",";
            assertEquals(prefix + "fresh_begin/" + sample + "/CHARGED_FIST/base_40/targets_" + targets[index]
                    + "/boost_" + (sample == targets.length) + ",0.000,0.000,0.000,0.000,PENDING", begins.get(index));
            String points = gains[index] + ".000";
            assertEquals(prefix + "finish/" + sample + "," + points + ",0.000,0.000," + points + ",ACCEPTED", finishes.get(index));
        }
    }

    @Test void simulatorAcceptsOverOneHundredInTwentyTicksAndRejectsAContactReplay() {
        String trace = simulatorTrace("throughput", 130);
        assertEquals(20, trace.lines().filter(line -> line.contains(",end_tick,")).count());
        assertEquals(List.of("throughput,0,finish/1,90.000,0.000,0.000,90.000,ACCEPTED",
                        "throughput,19,finish/2,40.000,0.000,0.000,130.000,ACCEPTED"),
                trace.lines().filter(line -> line.contains(",finish/")).toList());
        assertTrue(trace.contains("throughput,0,replayed_contact/1/target_1/phase_0,0.000,0.000,0.000,0.000,DUPLICATE_OR_STALE"));
    }

    @Test void simulatorAnomalyExportRetainsPauseAndReplayEvidence() {
        String trace = simulatorTrace("anomaly", 391.5);
        assertTrue(trace.contains("anomaly,61,end_tick,0.000,0.000,0.250,399.750,DECAY"));
        assertTrue(trace.contains("anomaly,62,end_paused_tick,0.000,0.000,0.000,399.750,PAUSED"));
        assertTrue(trace.contains("DUPLICATE_OR_STALE"));
    }

    private static String simulatorTrace(String scenario, double expectedBalance) {
        var bytes = new ByteArrayOutputStream();
        var out = new PrintStream(bytes, false, StandardCharsets.UTF_8);
        assertEquals(expectedBalance, RatingSimulator.run(scenario, out), scenario);
        String trace = bytes.toString(StandardCharsets.UTF_8);
        bytes.reset();
        assertEquals(expectedBalance, RatingSimulator.run(scenario, out), scenario);
        assertEquals(trace, bytes.toString(StandardCharsets.UTF_8), scenario);
        return trace;
    }

    private static RatingLedger.Change attack(RatingLedger ledger, long tick, long id, Move move, boolean effective) {
        ledger.beginAttack(id, move, move.base, false, false);
        ledger.contact(tick, id, TARGET, 0, effective, false);
        return ledger.finishAttack(id);
    }
}
