package dev.combatprototype.ability;

import dev.combatprototype.rating.AbilityRatingFixture;
import dev.combatprototype.rating.RatingRank;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import static dev.combatprototype.ability.Ability.*;
import static dev.combatprototype.ability.AbilityTransaction.Completion.*;
import static dev.combatprototype.ability.AbilityTransaction.Phase.*;
import static org.junit.jupiter.api.Assertions.*;

class AbilityTransactionTest {
    private static final UUID PLAYER = new UUID(0, 1);

    @Test void sc12EveryPriceExampleUsesOnlyTheHighestCommittedAbility() {
        record Example(int initial, Ability primary, Ability derived, int price, int remaining, RatingRank rank) {}
        var examples = List.of(
                new Example(750, PHASE_JAB, null, 250, 500, RatingRank.B),
                new Example(999, PHASE_JAB, null, 250, 749, RatingRank.B),
                new Example(850, PERFECT_PHASE, PHASE_JAB, 600, 250, RatingRank.C),
                new Example(900, SMALL_SWORD_DANCE, null, 500, 400, RatingRank.C),
                new Example(900, PERFECT_PHASE, SMALL_SWORD_DANCE, 600, 300, RatingRank.C),
                new Example(1000, TRIPLE_GRAB, null, 500, 500, RatingRank.B),
                new Example(1199, TRIPLE_GRAB, null, 500, 699, RatingRank.B),
                new Example(1100, TIME_STOP, TRIPLE_GRAB, 900, 200, RatingRank.D),
                new Example(1100, TIME_STOP, null, 900, 200, RatingRank.D),
                new Example(1300, TRIPLE_GRAB, null, 500, 800, RatingRank.A),
                new Example(1500, TIME_STOP, LARGE_SWORD_DANCE, 900, 600, RatingRank.B),
                new Example(1500, GARDEN_DOMAIN, null, 1000, 500, RatingRank.B),
                new Example(1500, BODYSLAM, null, 1500, 0, RatingRank.NONE),
                new Example(1500, DIMENSION_CUT, null, 1500, 0, RatingRank.NONE),
                new Example(1500, TIME_STOP, DIMENSION_CUT, 1500, 0, RatingRank.NONE),
                new Example(1300, TIME_STOP, GARDEN_DOMAIN, 1000, 300, RatingRank.C),
                new Example(900, PERFECT_PHASE, VOID_DOMAIN, 750, 150, RatingRank.D));
        for (var example : examples) {
            var rating = new AbilityRatingFixture(example.initial());
            var transaction = create(rating, example.primary());
            assertEquals(example.initial(), transaction.lockedScore(), example.toString());
            var primary = transaction.primary();
            if (example.derived() != null) {
                var derived = transaction.derive(2, example.derived(), primary);
                assertNotNull(derived, example.toString());
                assertTrue(transaction.close(derived, NORMAL));
            }
            assertTrue(transaction.close(primary, NORMAL));
            assertEquals(example.initial(), rating.score(), example.toString());
            assertTrue(transaction.settle());
            assertEquals(example.price(), transaction.highestCost(), example.toString());
            assertTrue(rating.settle(11, transaction.lock(), transaction.highestCost()));
            assertEquals(example.remaining(), rating.score(), example.toString());
            assertEquals(example.rank(), RatingRank.fromScore((int) rating.score()), example.toString());
        }
        var ssRating = new AbilityRatingFixture(1300);
        assertNull(ssRating.lock(10, 1, PHASE_JAB, true));
        assertEquals(1300, ssRating.score());
    }

    @Test void sc13AndSc14AClosedWorldSourceLeavesOnlyItsDerivedExecutionAndRejectsDuplicateCallbacks() {
        var rating = new AbilityRatingFixture(1500);
        var transaction = create(rating, TIME_STOP);
        var primary = transaction.primary();
        assertNull(transaction.derive(2, PHASE_JAB, primary));
        var ultimate = transaction.derive(3, DIMENSION_CUT, primary);
        assertNotNull(ultimate);
        assertEquals(primary.transactionId(), ultimate.transactionId());
        assertNotEquals(primary.executionId(), ultimate.executionId());
        assertNull(transaction.derive(4, TRIPLE_GRAB, primary));
        assertTrue(transaction.close(primary, NORMAL));
        assertFalse(transaction.close(primary, NORMAL));
        assertNull(transaction.derive(5, TRIPLE_GRAB, primary));
        assertEquals(WAITING_FOR_DERIVED, transaction.phase());
        assertFalse(transaction.settle());
        assertEquals(1500, rating.score());
        assertTrue(transaction.close(ultimate, NORMAL));
        assertTrue(transaction.settle());
        assertFalse(transaction.settle());
        assertEquals(SETTLED, transaction.phase());
        assertTrue(rating.settle(11, transaction.lock(), transaction.highestCost()));
        assertFalse(rating.settle(11, transaction.lock(), transaction.highestCost()));
        assertEquals(0, rating.score());
    }

    @Test void primaryWithNoDerivedExecutionSettlesAndRejectsALateDerivedRequest() {
        var rating = new AbilityRatingFixture(1500);
        var transaction = create(rating, TIME_STOP);
        var primary = transaction.primary();

        assertTrue(transaction.close(primary, NORMAL));
        assertEquals(FINISHED, transaction.phase());
        assertNull(transaction.derive(2, TRIPLE_GRAB, primary));
        assertEquals(FINISHED, transaction.phase());
        assertTrue(transaction.settle());
        assertEquals(900, transaction.highestCost());
        assertTrue(rating.settle(11, transaction.lock(), transaction.highestCost()));
        assertEquals(600, rating.score());

        var followUp = rating.lock(11, 3, TRIPLE_GRAB, true);
        assertNotNull(followUp);
        assertFalse(transaction.close(primary, NORMAL));
        assertFalse(transaction.settle());
        assertFalse(rating.settle(11, transaction.lock(), transaction.highestCost()));
        assertEquals(600, rating.score());
    }

    @Test void technicalFailuresRefundOnlyTheExecutionThatProducedNoBenefit() {
        var rating = new AbilityRatingFixture(1500);
        var transaction = create(rating, TIME_STOP);
        var primary = transaction.primary();
        var ultimate = transaction.derive(2, BODYSLAM, primary);
        assertTrue(transaction.benefit(primary));
        assertTrue(transaction.close(primary, NORMAL));
        assertTrue(transaction.close(ultimate, TECHNICAL_FAILURE));
        assertFalse(transaction.benefit(ultimate));
        assertEquals(900, transaction.highestCost());

        var benefited = create(new AbilityRatingFixture(1500), TIME_STOP);
        var benefitedUltimate = benefited.derive(2, BODYSLAM, benefited.primary());
        assertTrue(benefited.benefit(benefitedUltimate));
        assertTrue(benefited.close(benefitedUltimate, TECHNICAL_FAILURE));
        assertEquals(1500, benefited.highestCost());
        assertNull(benefited.derive(3, TRIPLE_GRAB, benefited.primary()));

        var purelyTechnical = create(new AbilityRatingFixture(1500), DIMENSION_CUT);
        assertTrue(purelyTechnical.close(purelyTechnical.primary(), TECHNICAL_FAILURE));
        assertEquals(0, purelyTechnical.highestCost());
    }

    @Test void aDerivedAbilityNeedsTheOriginalStillOpenSourceAndAvailableUnits() {
        var lowBalance = new AbilityRatingFixture(1000);
        var transaction = create(lowBalance, TIME_STOP);
        assertNull(transaction.derive(2, BODYSLAM, transaction.primary()));
        var another = create(new AbilityRatingFixture(1000), TIME_STOP);
        assertNull(transaction.derive(3, TRIPLE_GRAB, another.primary()));
        assertNotNull(transaction.derive(4, TRIPLE_GRAB, transaction.primary()));
        assertNull(transaction.derive(5, GARDEN_DOMAIN, transaction.primary()));
    }

    private static AbilityTransaction create(AbilityRatingFixture rating, Ability primary) {
        var lock = rating.lock(10, 1, primary, true);
        assertNotNull(lock);
        return new AbilityTransaction(PLAYER, Level.OVERWORLD, lock, primary);
    }
}
