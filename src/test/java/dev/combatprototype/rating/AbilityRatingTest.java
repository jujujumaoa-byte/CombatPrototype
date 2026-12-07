package dev.combatprototype.rating;

import org.junit.jupiter.api.Test;

import static dev.combatprototype.ability.Ability.*;
import static dev.combatprototype.rating.RatingLedger.Outcome.*;
import static dev.combatprototype.rating.RatingRules.UNITS_PER_POINT;
import static org.junit.jupiter.api.Assertions.*;

class AbilityRatingTest {
    @Test void ii48IndependentFollowupUsesCurrentAvailableBalanceAndEffectivePermission() {
        var rating = new AbilityRatingFixture(1500);
        var first = rating.lock(11, 1, TIME_STOP, true);
        assertNotNull(first);
        assertNull(rating.lock(12, 2, TRIPLE_GRAB, true));
        assertTrue(rating.settle(12, first, 900));
        assertEquals(600, rating.score());
        assertEquals(RatingRank.SSS, rating.progression.snapshot(12).effectiveRank());
        assertNull(rating.lock(12, 3, LARGE_SWORD_DANCE, true));
        assertNull(rating.lock(12, 4, TRIPLE_GRAB, false));
        var second = rating.lock(12, 5, TRIPLE_GRAB, true);
        assertNotNull(second);
        assertFalse(rating.settle(12, first, 900));
        assertTrue(rating.settle(12, second, 500));
        assertEquals(100, rating.score());
    }

    @Test void mergedBalanceKeepsOrderedPendingEventsWithoutMakingThemAvailableForDerivation() {
        var rating = new AbilityRatingFixture(750);
        rating.progression.record(11, -UNITS_PER_POINT);
        rating.progression.record(12, 51 * UNITS_PER_POINT);
        var lock = rating.lock(12, 1, PERFECT_PHASE, true);
        assertNotNull(lock);
        assertEquals(800, lock.lockedScore());
        assertFalse(lock.canAfford(VOID_DOMAIN.cost()));
        assertTrue(lock.canAfford(SMALL_SWORD_DANCE.cost()));
        assertEquals(0, lock.qualification().queuedEvents());
        assertTrue(rating.settle(13, lock, PERFECT_PHASE.cost()));
        assertEquals(200, rating.score());
    }

    @Test void deferredHurtMergesOnceUsingTheExistingDamageWindowWithoutFreeDecayOrCredits() {
        var rating = new AbilityRatingFixture(850);
        var lock = rating.lock(11, 1, PHASE_JAB, true);
        assertNotNull(lock);
        assertEquals(0, rating.ledger.damage(11, 2, true, 1, 100).delta());
        assertEquals(DAMAGE_WINDOW_COVERED, rating.ledger.damage(12, 3, true, 1, 100).outcome());
        assertEquals(0, rating.ledger.damage(12, 4, true, 20, 100).delta());
        assertEquals(DUPLICATE_OR_STALE, rating.ledger.damage(12, 4, true, 50, 100).outcome());
        rating.progression.record(13, 100 * UNITS_PER_POINT);
        assertEquals(0, rating.ledger.damage(31, 5, true, 5, 100).delta());
        assertEquals(130, lock.validHurtPenalty());
        assertEquals(850, rating.score());
        assertEquals(PAUSED, rating.ledger.endTick(101, false).outcome());
        assertTrue(rating.settle(102, lock, PHASE_JAB.cost()));
        assertEquals(470, rating.score());
        assertEquals(PAUSED, rating.ledger.endTick(102, false).outcome());
        assertFalse(rating.settle(102, lock, PHASE_JAB.cost()));
        assertEquals(470, rating.score());
    }

    @Test void technicalWaiverLeavesIndependentHurtAndPaidPriceClampsAtZero() {
        var rating = new AbilityRatingFixture(850);
        var lock = rating.lock(11, 1, VOID_DOMAIN, true);
        assertNotNull(lock);
        rating.ledger.damage(11, 2, true, 50, 100);
        assertTrue(rating.settle(12, lock, 0));
        assertEquals(700, rating.score());

        var secondRating = new AbilityRatingFixture(850);
        var paid = secondRating.lock(11, 1, VOID_DOMAIN, true);
        assertNotNull(paid);
        secondRating.ledger.damage(11, 2, true, 50, 100);
        assertTrue(secondRating.settle(12, paid, VOID_DOMAIN.cost()));
        assertEquals(0, secondRating.score());
    }
}
