package dev.combatprototype.playerrage;

import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static dev.combatprototype.playerrage.PlayerRageLedger.AttackKind.*;
import static org.junit.jupiter.api.Assertions.*;

class PlayerRageLedgerTest {
    private static final PlayerRageLedger.Context HEALTHY = atHealth(100);

    @ParameterizedTest
    @CsvSource({
            "0, 0", "0.01, 2", "0.99999, 2", "1, 8", "5, 8", "5.00001, 20",
            "15, 20", "15.00001, 35", "30, 35", "30.00001, 55"
    })
    void damageLossBands(double loss, double expected) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.damage(0, 1, loss, 0, false, HEALTHY);
        assertEquals(expected, ledger.rage());
    }

    @ParameterizedTest
    @CsvSource({
            "60.00001, 20", "60, 25", "35, 25", "34.99999, 32", "15, 32", "14.99999, 40"
    })
    void onlyDamageUsesPostSettlementHealthMultiplier(double health, double expected) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        var context = atHealth(health);
        ledger.damage(0, 1, 3, 5, false, context);
        assertEquals(expected, ledger.rage());
        ledger.knockback(0, 2, 0.25, context);
        ledger.failure(0, 3, NORMAL, false, context);
        assertEquals(expected + 8 + 5, ledger.rage());
    }

    @ParameterizedTest
    @CsvSource({
            "0, 0", "0.24999, 0", "0.25, 8", "1, 8", "1.00001, 14",
            "2, 14", "2.00001, 20", "4, 20", "4.00001, 25"
    })
    void attributableKnockbackBands(double distance, double expected) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.knockback(0, 1, distance, HEALTHY);
        assertEquals(expected, ledger.rage());
    }

    @ParameterizedTest
    @CsvSource({"NORMAL, 5", "SPRINT, 8", "CHARGED, 12", "ADVANCED, 18"})
    void committedFailureBandsAndFullBlock(PlayerRageLedger.AttackKind kind, double base) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.failure(0, 1, kind, false, HEALTHY);
        ledger.failure(0, 2, kind, true, HEALTHY);
        assertEquals(base + base * 0.75 * 0.50, ledger.rage());
    }

    @ParameterizedTest
    @EnumSource(Category.class)
    void repetitionAndRecoveryBoundaries(Category category) {
        for (int elapsed : new int[]{198, 200, 400}) {
            PlayerRageLedger ledger = new PlayerRageLedger();
            double[] multipliers = {1, 0.75, 0.5, 0.25, 0, 0};
            for (int tick = 0; tick < multipliers.length; tick++) {
                double before = ledger.rage();
                category.confirm(ledger, tick, tick);
                assertEquals(category.base * multipliers[tick], ledger.rage() - before);
            }
            ledger.advance(83, HEALTHY);
            assertEquals(category.base * 2.5, ledger.rage());
            ledger.advance(84, HEALTHY);
            assertEquals(category.base * 2.5 - 0.15, ledger.rage());
            int tick = 5 + elapsed;
            ledger.advance(tick, HEALTHY);
            double before = ledger.rage();
            category.confirm(ledger, tick, 6);
            double gain = ledger.rage() - before;
            assertEquals(category.base * (elapsed / 200) / 4, gain, 1e-10);
            System.out.printf(Locale.ROOT, "Recovery %s after %.1fs: %.3f -> %.3f (gain %.3f)%n",
                    category, elapsed / 20.0, before, ledger.rage(), gain);
        }
    }

    @Test
    void sameCauseDamageAndAbsoluteKnockbackOnlyAddTheDifference() {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.knockback(0, 1, 0.24, HEALTHY);
        ledger.damage(0, 1, 5, 0, false, HEALTHY);
        ledger.damage(0, 1, 5, 0, false, HEALTHY);
        ledger.knockback(0, 1, 0.25, HEALTHY);
        assertEquals(10.8, ledger.rage());
        ledger.knockback(1, 1, 1, HEALTHY);
        ledger.knockback(1, 1, 0.25, HEALTHY);
        ledger.failure(1, 1, ADVANCED, false, HEALTHY);
        assertEquals(10.8, ledger.rage());
        ledger.knockback(2, 1, 1.25, HEALTHY);
        assertEquals(16.8, ledger.rage());
        ledger.knockback(3, 2, 0.25, HEALTHY);
        ledger.knockback(3, 1, 4.25, HEALTHY);
        assertEquals(33.8, ledger.rage());
        ledger.failure(4, 3, ADVANCED, false, HEALTHY);
        ledger.failure(4, 3, ADVANCED, false, HEALTHY);
        assertEquals(51.8, ledger.rage());

        PlayerRageLedger reversed = new PlayerRageLedger();
        reversed.knockback(0, 1, 1.25, HEALTHY);
        reversed.damage(1, 1, 5, 0, false, HEALTHY);
        assertEquals(16.8, reversed.rage());
    }

    @Test
    void ineligibleAirSwingsWallsAndDamageNeverBuildRage() {
        var ineligible = new PlayerRageLedger.Context(100, 100, false, true);
        PlayerRageLedger ledger = new PlayerRageLedger();
        for (long cause = 0; cause < 30; cause++) {
            ledger.failure(cause, cause, ADVANCED, false, ineligible);
            ledger.knockback(cause, cause, 4.5, ineligible);
            ledger.knockback(cause, cause, 0.24, HEALTHY);
            ledger.damage(cause, cause, 80, 0, true, ineligible);
            ledger.damage(cause, cause, 0, 0, false, HEALTHY);
        }
        assertEquals(0, ledger.rage());
        assertTrue(ledger.takeCandidate().isEmpty());
        ledger.failure(30, 29, ADVANCED, false, HEALTHY);
        assertEquals(18, ledger.rage());
    }

    @ParameterizedTest
    @CsvSource({"3, 0, 24.85", "0, 2, 24.85", "2, 1, 37"})
    void decayUsesElapsedTicksAndExpiresEachActivityWindow(int hits, int dodges, double expected) {
        PlayerRageLedger jumped = activityFixture(hits, dodges);
        PlayerRageLedger stepped = activityFixture(hits, dodges);
        jumped.advance(200, HEALTHY);
        for (int tick = 4; tick <= 200; tick++) stepped.advance(tick, HEALTHY);
        assertEquals(expected, jumped.rage());
        assertEquals(jumped.rage(), stepped.rage());
        jumped.advance(Long.MAX_VALUE, HEALTHY);
        assertEquals(0, jumped.rage());
    }

    @ParameterizedTest
    @CsvSource({"100, 15, true", "101, 15, false", "100, 15.00001, false"})
    void d1UsesFiveSecondsAndIncludesAbsorptionLoss(int crossing, double health, boolean qualifies) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.damage(0, 1, 0, 31, false, atHealth(15));
        ledger.damage(0, 2, 0, 31, false, atHealth(14));
        ledger.knockback(0, 2, 5, atHealth(14));
        ledger.failure(90, 3, ADVANCED, false, atHealth(health));
        ledger.hit(90, atHealth(health));
        ledger.failure(crossing, 4, CHARGED, false, atHealth(health));
        assertEquals(qualifies ? 200 : 160, ledger.rage());
        if (qualifies) {
            assertEquals(new PlayerRageLedger.Candidate(crossing, 4, false, true, false, false),
                    ledger.takeCandidate().orElseThrow());
        } else {
            assertTrue(ledger.takeCandidate().isEmpty());
        }
    }

    @ParameterizedTest
    @CsvSource({"159, false", "160, true", "199, true"})
    void d2AtFullHealthChecksTheEightSecondHitBoundary(int tick, boolean qualifies) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.hit(0, HEALTHY);
        for (int cause = 1; cause <= 4; cause++) {
            ledger.damage(tick, cause, 0, 31, false, HEALTHY);
            ledger.knockback(tick, cause, 5, HEALTHY);
        }
        for (int cause = 5; cause <= 7; cause++) ledger.failure(tick, cause, ADVANCED, false, HEALTHY);
        assertEquals(199.875, ledger.rage());
        ledger.failure(tick, 8, ADVANCED, false, HEALTHY);
        double after = ledger.rage();
        var candidate = ledger.takeCandidate();
        System.out.printf(Locale.ROOT, "D2 last hit age %d ticks at full HP: rage %.3f, candidate %s%n",
                tick, after, candidate);
        assertEquals(qualifies ? 200 : 160, after);
        if (qualifies) {
            assertEquals(new PlayerRageLedger.Candidate(tick, 8, false, false, true, false), candidate.orElseThrow());
        } else {
            assertTrue(candidate.isEmpty());
        }
        ledger.advance(tick + 1, HEALTHY);
        assertTrue(ledger.takeCandidate().isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"300, true", "301, false"})
    void d2FifthCauseMustStillBeInsideFifteenSeconds(int crossing, boolean qualifies) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.knockback(0, 5, 0.25, HEALTHY);
        buildFourDamageCauses(ledger, 299);
        ledger.knockback(crossing, 2, 0.25, HEALTHY);
        assertEquals(qualifies ? 200 : 160, ledger.rage());
        assertEquals(qualifies, ledger.takeCandidate().map(PlayerRageLedger.Candidate::d2).orElse(false));
    }

    @ParameterizedTest
    @CsvSource({"true, true", "false, false"})
    void d2CountsGenuineZeroGainAsOneIndependentCause(boolean genuineFifth, boolean qualifies) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.damage(0, 1, 0, 31, false, atHealth(34));
        for (int cause = 2; cause <= 4; cause++) ledger.damage(0, cause, 0, 31, false, atHealth(57));
        ledger.knockback(0, 1, 5, HEALTHY);
        assertEquals(199.875, ledger.rage());
        ledger.damage(1, 5, 0, genuineFifth ? 31 : 0, false, HEALTHY);
        ledger.damage(1, 5, 0, genuineFifth ? 31 : 0, false, HEALTHY);
        assertEquals(199.875, ledger.rage());
        ledger.knockback(1, 2, 0.25, HEALTHY);
        assertEquals(qualifies ? 200 : 160, ledger.rage());
        assertEquals(qualifies, ledger.takeCandidate().map(PlayerRageLedger.Candidate::d2).orElse(false));
    }

    @ParameterizedTest
    @CsvSource({"50, 60, 0, true", "51, 60, 0, false", "50, 59, 1, false", "100, 60, 0, false"})
    void d3AtFiftyPercentAfterHealingCountsOnlyActualHpLoss(
            double healedHealth, double hpLost, double absorbed, boolean qualifies) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.damage(0, 1, 0, 31, false, atHealth(14));
        ledger.knockback(0, 1, 5, atHealth(14));
        ledger.failure(1, 2, ADVANCED, false, atHealth(14));
        ledger.knockback(2, 3, 1.5, HEALTHY);
        ledger.damage(3, 4, hpLost, absorbed, false, atHealth(100 - hpLost));
        ledger.advance(4, atHealth(healedHealth));
        ledger.hit(4, atHealth(healedHealth));
        assertEquals(198.8125, ledger.rage());
        ledger.failure(5, 5, NORMAL, false, atHealth(healedHealth));
        double after = ledger.rage();
        var candidate = ledger.takeCandidate();
        System.out.printf(Locale.ROOT, "D3 healing: HP loss %.0f, absorption %.0f, current HP %.0f%%:"
                        + " 198.8125 -> %.4f, candidate %s%n", hpLost, absorbed, healedHealth, after, candidate);
        assertEquals(qualifies ? 200 : 160, after);
        if (qualifies) {
            assertEquals(new PlayerRageLedger.Candidate(5, 5, false, false, false, true),
                    candidate.orElseThrow());
        } else {
            assertTrue(candidate.isEmpty());
        }
    }

    @ParameterizedTest
    @CsvSource({"200, true", "201, false"})
    void d3HpHistoryIncludesTheTenSecondBoundary(int crossing, boolean qualifies) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.damage(0, 1, 0, 31, false, atHealth(14));
        ledger.damage(0, 2, 60, 0, false, atHealth(40));
        ledger.failure(1, 3, ADVANCED, false, atHealth(40));
        ledger.failure(2, 4, ADVANCED, false, atHealth(40));
        ledger.failure(3, 5, CHARGED, false, atHealth(40));
        ledger.hit(crossing - 1, atHealth(50));
        ledger.knockback(crossing, 6, 5, atHealth(50));
        double after = ledger.rage();
        var candidate = ledger.takeCandidate();
        System.out.printf(Locale.ROOT, "D3 HP history age %d ticks: rage %.4f, candidate %s%n",
                crossing, after, candidate);
        assertEquals(qualifies ? 200 : 160, after);
        assertEquals(qualifies, candidate.map(PlayerRageLedger.Candidate::d3).orElse(false));
    }

    @ParameterizedTest
    @CsvSource({"duplicate, false", "miss, true", "knockback, true"})
    void d3AcceptsIndependentFrustrationWithoutAnotherHealthLoss(String additionalEvent, boolean qualifies) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.damage(0, 1, 0, 31, false, atHealth(14));
        ledger.damage(0, 2, 0, 31, false, atHealth(14));
        ledger.hit(201, atHealth(50));
        ledger.knockback(201, 4, 0.25, atHealth(50));
        switch (additionalEvent) {
            case "miss" -> ledger.failure(201, 3, NORMAL, false, atHealth(50));
            case "knockback" -> ledger.knockback(201, 3, 0.25, atHealth(50));
            case "duplicate" -> ledger.knockback(201, 4, 0.25, atHealth(50));
            default -> throw new IllegalArgumentException(additionalEvent);
        }
        ledger.damage(201, 4, 60, 0, false, atHealth(50));
        assertEquals(qualifies ? 200 : 160, ledger.rage());
        var candidate = ledger.takeCandidate();
        if (qualifies) {
            assertEquals(new PlayerRageLedger.Candidate(201, 4, false, false, false, true), candidate.orElseThrow());
        } else {
            assertTrue(candidate.isEmpty());
        }
    }

    @ParameterizedTest
    @CsvSource({"0, 104", "1, 78", "2, 52", "3, 26", "4, 0", "5, 0"})
    void confirmedLethalUsesOrdinaryDamageRepetition(int priorDamageCount, double expected) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        for (int i = 0; i < priorDamageCount; i++) ledger.damage(0, i, 0.1, 0, false, HEALTHY);
        double before = ledger.rage();
        ledger.damage(0, 10, 1000, 0, true, atHealth(0));
        double gain = ledger.rage() - before;
        System.out.printf(Locale.ROOT, "Lethal damage event %d: gain %.3f%n", priorDamageCount + 1, gain);
        assertEquals(expected, gain);
        assertTrue(ledger.takeCandidate().isEmpty());
    }

    @Test
    void confirmedLethalCanQualifyIndependentlyAtTwoHundred() {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.damage(0, 1, 0, 31, false, atHealth(14));
        ledger.failure(1, 2, ADVANCED, false, HEALTHY);
        ledger.damage(2, 3, 0, 0, true, atHealth(0));
        assertEquals(128, ledger.rage());
        ledger.damage(2, 3, 1, 0, true, HEALTHY);
        ledger.knockback(2, 4, 5, HEALTHY);
        assertTrue(ledger.takeCandidate(2, 0).isEmpty());
        assertTrue(ledger.takeCandidate(2, 4).isEmpty());
        assertTrue(ledger.takeCandidate(3, 3).isEmpty());
        assertEquals(200, ledger.rage());
        assertEquals(new PlayerRageLedger.Candidate(2, 3, true, false, false, false),
                ledger.takeCandidate(2, 3).orElseThrow());
        assertTrue(ledger.takeCandidate(2, 3).isEmpty());
    }

    @Test
    void verifiedLandingIncreasesOriginalDamageEntitlementWithoutAnotherRepetition() {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.damage(0, 1, 5, 0, false, HEALTHY);
        ledger.knockback(1, 1, 1.1, HEALTHY);
        assertEquals(16.8, ledger.rage());
        ledger.landingDamage(2, 1, 20, 0, false, atHealth(50));
        assertEquals(48.65, ledger.rage());
        ledger.landingDamage(2, 1, 20, 0, false, atHealth(50));
        ledger.damage(3, 2, 5, 0, false, HEALTHY);
        assertEquals(54.65, ledger.rage());
    }

    @Test
    void landingHealthLossCountsForD3AndRetainsOriginalCause() {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.damage(0, 1, 0, 31, false, atHealth(14));
        ledger.damage(1, 2, 23, 0, false, atHealth(45));
        ledger.landingDamage(2, 2, 37, 0, false, atHealth(45));
        ledger.knockback(3, 2, 4.1, atHealth(50));
        ledger.knockback(4, 3, 4.1, atHealth(50));
        ledger.failure(5, 4, ADVANCED, false, atHealth(50));
        var candidate = ledger.takeCandidate().orElseThrow();
        assertFalse(candidate.d1());
        assertFalse(candidate.d2());
        assertTrue(candidate.d3());
    }

    @Test
    void fifthLethalCannotCrossOrReplacePendingCandidate() {
        PlayerRageLedger ledger = fourDamageCauses();
        ledger.damage(0, 5, 100, 0, true, atHealth(0));
        assertEquals(199.875, ledger.rage());
        assertTrue(ledger.takeCandidate().isEmpty());

        ledger = fourDamageCauses();
        ledger.failure(0, 5, NORMAL, false, HEALTHY);
        assertEquals(200, ledger.rage());
        ledger.damage(0, 6, 100, 0, true, atHealth(0));
        assertTrue(ledger.takeCandidate(0, 5).isEmpty());
        assertTrue(ledger.takeCandidate(0, 6).isEmpty());
        assertEquals(new PlayerRageLedger.Candidate(0, 5, false, false, true, false),
                ledger.takeCandidate(0, 0).orElseThrow());
        assertEquals(0, ledger.rage());
        assertTrue(ledger.takeCandidate(0, 0).isEmpty());
    }

    @Test
    void lockClearsPendingAndNoLockedRewardCanBeReplayed() {
        PlayerRageLedger ledger = fourDamageCauses();
        ledger.failure(0, 5, NORMAL, false, HEALTHY);
        var locked = new PlayerRageLedger.Context(100, 100, true, false);
        ledger.advance(0, locked);
        assertEquals(0, ledger.rage());
        assertTrue(ledger.takeCandidate().isEmpty());
        ledger.knockback(1, 6, 5, locked);
        ledger.knockback(2, 6, 5, HEALTHY);
        assertEquals(0, ledger.rage());
        ledger.knockback(2, 7, 5, HEALTHY);
        assertEquals(12.5, ledger.rage());
    }

    @Test
    void unclaimedCandidateExpiresAndDoesNotWaitAtFull() {
        PlayerRageLedger ledger = fourDamageCauses();
        ledger.failure(0, 5, NORMAL, false, HEALTHY);
        ledger.advance(1, HEALTHY);
        assertEquals(160, ledger.rage());
        assertTrue(ledger.takeCandidate().isEmpty());
    }

    @Test
    void cancelledCandidateFallsTo160AndCannotResurfaceDuringTheSameTick() {
        PlayerRageLedger ledger = fourDamageCauses();
        ledger.failure(0, 5, NORMAL, false, HEALTHY);
        assertEquals(200, ledger.rage());

        ledger.cancelCandidate();
        assertEquals(160, ledger.rage());
        ledger.damage(0, 6, 100, 0, true, atHealth(0));
        assertEquals(160, ledger.rage());
        assertTrue(ledger.takeCandidate(0, 6).isEmpty());
        assertTrue(ledger.takeCandidate(0, 0).isEmpty());

        ledger.knockback(0, 7, 5, HEALTHY);
        ledger.knockback(0, 8, 5, HEALTHY);
        ledger.failure(0, 9, ADVANCED, false, HEALTHY);
        assertEquals(new PlayerRageLedger.Candidate(0, 9, false, false, true, false),
                ledger.takeCandidate(0, 0).orElseThrow());
    }

    @Test
    void naturalNonlethalReplayFromZero() {
        PlayerRageLedger ledger = new PlayerRageLedger();
        trace(ledger, 0, "fresh", 20, 0);
        ledger.damage(0, 1, 8, 0, false, new PlayerRageLedger.Context(12, 20, true, true));
        trace(ledger, 0, "damage 8 HP", 12, 68.75);
        ledger.knockback(6, 1, 3, new PlayerRageLedger.Context(12, 20, true, true));
        trace(ledger, 6, "same cause knockback 3", 12, 75.75);
        ledger.failure(22, 2, CHARGED, false, new PlayerRageLedger.Context(12, 20, true, true));
        trace(ledger, 22, "charged miss", 12, 87.75);
        ledger.damage(49, 3, 6, 0, false, new PlayerRageLedger.Context(6, 20, true, true));
        trace(ledger, 49, "damage 6 HP", 6, 129.75);
        ledger.knockback(55, 3, 2.2, new PlayerRageLedger.Context(6, 20, true, true));
        trace(ledger, 55, "same cause knockback 2.2", 6, 135);
        ledger.failure(72, 4, ADVANCED, false, new PlayerRageLedger.Context(6, 20, true, true));
        trace(ledger, 72, "advanced miss", 6, 148.5);
        ledger.knockback(91, 5, 2.2, new PlayerRageLedger.Context(6, 20, true, true));
        trace(ledger, 91, "independent knockback 2.2", 6, 158.5);
        ledger.damage(109, 6, 4, 0, false, new PlayerRageLedger.Context(2, 20, true, true));
        trace(ledger, 109, "damage 4 HP", 2, 193.5);
        ledger.knockback(114, 6, 1.8, new PlayerRageLedger.Context(2, 20, true, true));
        trace(ledger, 114, "same cause knockback 1.8", 2, 194.725);
        ledger.failure(132, 7, CHARGED, false, new PlayerRageLedger.Context(2, 20, true, true));
        trace(ledger, 132, "charged miss", 2, 200);
        var candidate = ledger.takeCandidate().orElseThrow();
        System.out.println("Natural replay " + candidate);
        assertEquals(new PlayerRageLedger.Candidate(132, 7, false, true, true, true), candidate);
        assertEquals(0, ledger.rage());
    }

    private static PlayerRageLedger.Context atHealth(double health) {
        return new PlayerRageLedger.Context(health, 100, true, true);
    }

    private static PlayerRageLedger activityFixture(int hits, int dodges) {
        PlayerRageLedger ledger = new PlayerRageLedger();
        ledger.damage(0, 1, 31, 0, false, HEALTHY);
        for (int tick = 1; tick <= 3; tick++) {
            if (tick <= hits) ledger.hit(tick, HEALTHY);
            if (tick <= dodges) ledger.dodge(tick, HEALTHY);
        }
        return ledger;
    }

    private static PlayerRageLedger fourDamageCauses() {
        PlayerRageLedger ledger = new PlayerRageLedger();
        buildFourDamageCauses(ledger, 0);
        return ledger;
    }

    private static void buildFourDamageCauses(PlayerRageLedger ledger, int tick) {
        ledger.damage(tick, 1, 0, 31, false, atHealth(34));
        for (int cause = 2; cause <= 4; cause++) ledger.damage(tick, cause, 0, 31, false, atHealth(57));
        ledger.knockback(tick, 1, 5, HEALTHY);
        assertEquals(199.875, ledger.rage());
    }

    private static void trace(PlayerRageLedger ledger, int tick, String event, int health, double expected) {
        System.out.printf(Locale.ROOT, "Natural replay tick %3d, %-26s HP %2d/20, rage %.3f%n",
                tick, event, health, ledger.rage());
        assertEquals(expected, ledger.rage());
    }

    private enum Category {
        DAMAGE(20), KNOCKBACK(25), FAILURE(18);

        private final double base;

        Category(double base) {
            this.base = base;
        }

        private void confirm(PlayerRageLedger ledger, int tick, long cause) {
            switch (this) {
                case DAMAGE -> ledger.damage(tick, cause, 8, 0, false, HEALTHY);
                case KNOCKBACK -> ledger.knockback(tick, cause, 5, HEALTHY);
                case FAILURE -> ledger.failure(tick, cause, ADVANCED, false, HEALTHY);
            }
        }
    }
}
