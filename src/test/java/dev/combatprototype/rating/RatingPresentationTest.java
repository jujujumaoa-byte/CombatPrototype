package dev.combatprototype.rating;

import dev.combatprototype.rating.RatingPresentation.Spend;
import org.junit.jupiter.api.Test;

import static dev.combatprototype.rating.RatingRank.*;
import static dev.combatprototype.rating.RatingRank.Permission.LARGE_DERIVATION;
import static dev.combatprototype.rating.RatingRank.Permission.SMALL_DERIVATION;
import static dev.combatprototype.rating.RatingRules.UNITS_PER_POINT;
import static org.junit.jupiter.api.Assertions.*;

class RatingPresentationTest {
    @Test void settlementSeparatesThePriceFromHurtAndClearsNoExtraFill() {
        var progression = established(950);
        var lock = progression.tryLockAbility(11, 1, SMALL_DERIVATION, 100, true);
        assertNotNull(lock);
        assertEquals(A, RatingPresentation.landing(progression.projectedUnits(), 100));
        assertTrue(progression.recordAbilityHurt(12, units(-75)));
        var before = progression.snapshot(13);
        assertEquals(units(950), before.projectedUnits());
        assertTrue(progression.settleAbility(13, lock, 100, false));
        var fee = RatingPresentation.settledSpend(Spend.NONE, before, 100);
        assertEquals(1, fee.id());
        assertEquals(A, fee.rank());
        assertEquals(units(950), fee.fromUnits());
        assertEquals(units(850), fee.toUnits());
        assertEquals(new RatingPresentation.SpendShares(1000, 895), RatingPresentation.spendShares(fee));
        assertEquals(100, RatingPresentation.fill(A, progression.projectedUnits()));
        assertFalse(progression.settleAbility(13, lock, 100, false));
    }

    @Test void crossingFromSssBurnsOnlyTheFeeAndKeepsTheLandingRank() {
        var progression = established(RatingRules.MAX_SCORE);
        var commitment = progression.tryCommit(11, 1, LARGE_DERIVATION, 450, true);
        assertNotNull(commitment);
        assertEquals(S, RatingPresentation.landing(progression.projectedUnits(), progression.ordinaryCommittedCost()));
        var fee = settle(progression, 12, commitment, RatingProgression.Settlement.CONSUMED, Spend.NONE);
        assertEquals(SSS, fee.rank());
        assertEquals(new RatingPresentation.SpendShares(1000, 700), RatingPresentation.spendShares(fee));
        assertEquals(SSS, progression.snapshot(12).effectiveRank());
        assertEquals(S, progression.snapshot(12).projectedRank());
        assertEquals(250, RatingPresentation.fill(S, progression.projectedUnits()));
        assertNull(RatingPresentation.landing(progression.projectedUnits(), progression.ordinaryCommittedCost()));
    }

    @Test void landingIncludesDeferredHurtWithoutChargingItAsPartOfTheFee() {
        var progression = established(950);
        var lock = progression.tryLockAbility(11, 1, SMALL_DERIVATION, 150, true);
        assertNotNull(lock);
        assertEquals(A, RatingPresentation.landing(progression.projectedUnitsAfterAbilityHurt(), 150));
        assertTrue(progression.recordAbilityHurt(12, units(-75)));
        assertEquals(B, RatingPresentation.landing(progression.projectedUnitsAfterAbilityHurt(), 150));

        var before = progression.snapshot(13);
        assertTrue(progression.settleAbility(13, lock, 150, false));
        assertEquals(B, progression.snapshot(13).projectedRank());
        var fee = RatingPresentation.settledSpend(Spend.NONE, before, 150);
        assertEquals(units(800), fee.toUnits());
    }

    @Test void aFeeAtTheBandFloorIsVisibleEvenWithNoBandFill() {
        var progression = established(750);
        var commitment = progression.tryCommit(11, 1, SMALL_DERIVATION, 25, true);
        assertNotNull(commitment);
        var fee = settle(progression, 12, commitment, RatingProgression.Settlement.CONSUMED, Spend.NONE);
        assertEquals(0, RatingPresentation.fill(A, fee.fromUnits()));
        assertEquals(0, RatingPresentation.fill(A, fee.toUnits()));
        assertEquals(new RatingPresentation.SpendShares(1000, 967), RatingPresentation.spendShares(fee));
    }

    @Test void roundingPreservesTheDifferenceBetweenPartialAndTotalLoss() {
        assertEquals(new RatingPresentation.SpendShares(1000, 1),
                RatingPresentation.spendShares(new Spend(1, A, units(750) + 1, 1)));
        assertEquals(new RatingPresentation.SpendShares(1000, 0),
                RatingPresentation.spendShares(new Spend(1, A, units(750), 0)));
    }

    @Test void unpaidCleanupDeathAndEmergencyDoNotCreateASpend() {
        var progression = established(950);
        var failure = progression.tryLockAbility(11, 1, SMALL_DERIVATION, 100, true);
        assertTrue(progression.recordAbilityHurt(12, units(-75)));
        var before = progression.snapshot(13);
        assertTrue(progression.settleAbility(13, failure, 0, false));
        assertEquals(units(875), progression.projectedUnits());
        var noSpend = RatingPresentation.settledSpend(Spend.NONE, before, 0);
        assertEquals(0, noSpend.id());
        assertEquals(new RatingPresentation.SpendShares(0, 0), RatingPresentation.spendShares(noSpend));
        var death = progression.tryLockAbility(14, 2, SMALL_DERIVATION, 100, true);
        assertTrue(progression.settleAbility(15, death, 0, true));
        progression.clear();
        assertTrue(progression.enterEmergency(3));
        assertEquals(SSS, progression.snapshot(16).effectiveRank());
        assertEquals(-1, progression.snapshot(16).sssDeadline());
        assertEquals(noSpend, RatingPresentation.settledSpend(noSpend, progression.snapshot(16), 100));
        assertTrue(progression.exitEmergency(3));
    }

    @Test void waivedFeeDoesNotStartAnotherSpend() {
        var progression = established(950);
        var paid = progression.tryCommit(11, 1, SMALL_DERIVATION, 100, true);
        var lastSpend = settle(progression, 12, paid, RatingProgression.Settlement.CONSUMED, Spend.NONE);
        assertEquals(1, lastSpend.id());

        var waived = progression.tryCommit(13, 2, SMALL_DERIVATION, 100, true);
        assertEquals(lastSpend, settle(progression, 14, waived, RatingProgression.Settlement.NO_CONSUMPTION, lastSpend));
        assertEquals(units(850), progression.projectedUnits());
    }

    @Test void rageThresholdsExposeOnlyThreeBands() {
        assertEquals(0, RatingPresentation.rageBand(139.99));
        assertEquals(1, RatingPresentation.rageBand(140));
        assertEquals(1, RatingPresentation.rageBand(169.99));
        assertEquals(2, RatingPresentation.rageBand(170));
    }

    private static Spend settle(RatingProgression progression, long tick, RatingProgression.Commitment commitment,
                                RatingProgression.Settlement settlement, Spend previous) {
        var before = progression.snapshot(tick);
        assertTrue(progression.settle(tick, commitment, settlement));
        return RatingPresentation.settledSpend(previous, before,
                settlement == RatingProgression.Settlement.CONSUMED ? commitment.costPoints() : 0);
    }

    private static RatingProgression established(int points) {
        var progression = new RatingProgression(0);
        progression.record(0, units(points));
        progression.maintain(10, false);
        return progression;
    }

    private static int units(int points) { return points * UNITS_PER_POINT; }
}
