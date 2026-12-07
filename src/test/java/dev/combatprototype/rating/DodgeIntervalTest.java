package dev.combatprototype.rating;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static dev.combatprototype.rating.DodgeInterval.Threat.*;
import static dev.combatprototype.rating.RatingLedger.Outcome.*;
import static dev.combatprototype.rating.RatingRules.Move.SWORD_SWEEP;
import static org.junit.jupiter.api.Assertions.*;

class DodgeIntervalTest {
    private static final UUID TARGET = new UUID(0, 1);

    @ParameterizedTest
    @CsvSource({"20, 30, 37.5", "60, 90, 112.5", "100, 150, 187.5"})
    void oneThreeAndFiveSecondsPayTheSpecifiedRates(int ticks, double normalPoints, double extremePoints) {
        assertIntervalAward(ticks, NORMAL_AVOIDANCE, normalPoints);
        assertIntervalAward(ticks, EXTREME_AVOIDANCE, extremePoints);
    }

    @ParameterizedTest
    @CsvSource({"199, 298.5, 373.125", "200, 300, 375", "201, 300, 375", "240, 300, 375"})
    void tenSecondsCapsBothMultipliers(int ticks, double normalPoints, double extremePoints) {
        assertIntervalAward(ticks, NORMAL_AVOIDANCE, normalPoints);
        assertIntervalAward(ticks, EXTREME_AVOIDANCE, extremePoints);
    }

    @Test void frequentRedemptionsKeepFractionalPointsWithoutReusingTime() {
        var ledger = new RatingLedger();
        for (long tick = 1; tick <= 40; tick += 2) {
            assertEquals(1.5, settle(ledger, tick, NORMAL_AVOIDANCE).delta());
            assertEquals(1.875, settle(ledger, tick + 1, EXTREME_AVOIDANCE).delta());
        }
        assertEquals(67.5, ledger.score());
    }

    @Test void sameTickFormalCommitKeepsDodgeAndHitAwardsIndependent() {
        var ledger = new RatingLedger();
        accrue(ledger, 20);

        assertEquals(PENDING, ledger.beginAttack(1, SWORD_SWEEP, SWORD_SWEEP.base, false, false).outcome());
        ledger.interval().commit(21);
        assertEquals(PENDING, ledger.contact(21, 1, TARGET, 0, true, false).outcome());
        assertEquals(50, ledger.creditStepReinforcement(21, 1).delta());
        assertEquals(30, ledger.finishAttack(21, 1).delta());
        assertEquals(37.5, settle(ledger, 21, EXTREME_AVOIDANCE).delta());
        assertEquals(117.5, ledger.score());
        assertEquals(1.5, settle(ledger, 22, NORMAL_AVOIDANCE).delta());
    }

    @Test void formalCommitResetsTheIntervalEvenWhenTheAttackMisses() {
        var ledger = new RatingLedger();
        accrue(ledger, 20);

        assertEquals(PENDING, ledger.beginAttack(1, SWORD_SWEEP, SWORD_SWEEP.base, false, false).outcome());
        ledger.interval().commit(21);
        assertEquals(NO_EFFECTIVE_CONTACT, ledger.finishAttack(21, 1).outcome());
        assertEquals(0, settle(ledger, 21, CREDIBLE).delta());
        assertEquals(1.5, settle(ledger, 22, NORMAL_AVOIDANCE).delta());
    }

    @Test void endOfTickSettlementCreditsTheHighestMultiplierSelectedByTheConsumerOnlyOnce() {
        var ledger = new RatingLedger();
        accrue(ledger, 19);

        assertEquals(37.5, settle(ledger, 20, EXTREME_AVOIDANCE).delta());
        assertEquals(0, settle(ledger, 20, NORMAL_AVOIDANCE).delta());
        assertEquals(0, settle(ledger, 20, EXTREME_AVOIDANCE).delta());
        assertEquals(0, settle(ledger, 19, EXTREME_AVOIDANCE).delta());
        assertEquals(37.5, ledger.score());
        assertEquals(1.5, settle(ledger, 21, NORMAL_AVOIDANCE).delta());
    }

    @Test void basicParryReachesBAndClearsIntervalWithoutADodgeAward() {
        var ledger = new RatingLedger();
        accrue(ledger, 19);

        assertEquals(ACCEPTED, ledger.defense(20, 1, true, false).outcome());
        assertEquals(500, ledger.score());
        assertEquals(0, settle(ledger, 20, EXTREME_AVOIDANCE).delta());
        assertEquals(1.5, settle(ledger, 21, NORMAL_AVOIDANCE).delta());
    }

    @Test void hostileDamageAppliesItsPenaltyWithoutClearingTheInterval() {
        var ledger = new RatingLedger(100);
        accrue(ledger, 19);

        assertEquals(-30, ledger.damage(20, 1, true, 1, 20).delta());
        assertEquals(70, ledger.score());
        assertEquals(30, settle(ledger, 20, NORMAL_AVOIDANCE).delta());
        assertEquals(100, ledger.score());
    }

    @Test void advancedTransactionClearsStoredTimeAndPausesUntilItEnds() {
        var ledger = new RatingLedger();
        accrue(ledger, 20);

        for (long tick = 21; tick <= 40; tick++) {
            ledger.interval().advanced(tick);
            assertEquals(0, settle(ledger, tick, CREDIBLE).delta());
        }
        ledger.interval().advanced(41);
        assertEquals(0, settle(ledger, 41, EXTREME_AVOIDANCE).delta());
        assertEquals(1.875, settle(ledger, 42, EXTREME_AVOIDANCE).delta());
    }

    @Test void uninteractiveBossPauseFreezesIntervalDisengagementAndDecay() {
        var ledger = new RatingLedger(300);
        accrue(ledger, 19);

        for (long tick = 20; tick <= 199; tick++) {
            assertEquals(0, settle(ledger, tick, NONE, true).delta());
            assertEquals(0, ledger.endTick(tick, true).delta());
        }
        assertEquals(300, ledger.score());
        assertEquals(30, settle(ledger, 200, NORMAL_AVOIDANCE).delta());
    }

    @Test void credibleBossThreatsStillAccrueAndCanBeRedeemed() {
        var ledger = new RatingLedger();
        accrue(ledger, 18);

        assertEquals(0, settle(ledger, 19, CREDIBLE, true).delta());
        assertEquals(30, settle(ledger, 20, NORMAL_AVOIDANCE, true).delta());
    }

    @Test void idleTimeDoesNotAccrueAndCredibleThreatBreaksTheIdleStreak() {
        var ledger = new RatingLedger();
        accrue(ledger, 18);

        for (long tick = 19; tick <= 177; tick++) assertEquals(0, settle(ledger, tick, NONE).delta());
        assertEquals(0, settle(ledger, 178, CREDIBLE).delta());
        for (long tick = 179; tick <= 337; tick++) assertEquals(0, settle(ledger, tick, NONE).delta());
        assertEquals(30, settle(ledger, 338, NORMAL_AVOIDANCE).delta());
    }

    @Test void eightSecondsWithoutCredibleThreatClearsTimeAndSignalsDisengagementOnce() {
        var ledger = new RatingLedger();
        var disengagements = new AtomicInteger();
        accrue(ledger, 20);

        for (long tick = 21; tick <= 179; tick++) assertEquals(0, settle(ledger, tick, NONE).delta());
        assertEquals(0, ledger.finishCombatTick(180, NONE, false, disengagements::incrementAndGet).delta());
        assertEquals(1, disengagements.get());
        assertEquals(0, settle(ledger, 180, NONE).delta());
        assertEquals(0, settle(ledger, 181, NONE).delta());
        assertEquals(1.5, settle(ledger, 182, NORMAL_AVOIDANCE).delta());
    }

    private static void assertIntervalAward(int ticks, DodgeInterval.Threat threat, double expectedPoints) {
        var ledger = new RatingLedger();
        accrue(ledger, ticks - 1);
        var award = settle(ledger, ticks, threat);
        assertEquals(ACCEPTED, award.outcome());
        assertEquals(expectedPoints, award.delta(), threat.name());
    }

    private static void accrue(RatingLedger ledger, int ticks) {
        for (long tick = 1; tick <= ticks; tick++) assertEquals(0, settle(ledger, tick, CREDIBLE).delta());
    }

    private static RatingLedger.Change settle(RatingLedger ledger, long tick, DodgeInterval.Threat threat) {
        return settle(ledger, tick, threat, false);
    }

    private static RatingLedger.Change settle(RatingLedger ledger, long tick, DodgeInterval.Threat threat,
                                               boolean bossPaused) {
        return ledger.finishCombatTick(tick, threat, bossPaused, DodgeIntervalTest::unexpectedDisengagement);
    }

    private static void unexpectedDisengagement() {
        fail("Unexpected disengagement");
    }
}
