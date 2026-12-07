package dev.combatprototype.rating;

import dev.combatprototype.ability.Ability;
import dev.combatprototype.rating.RatingProgression.AbilityLock;

import static dev.combatprototype.rating.RatingRules.UNITS_PER_POINT;

/** Establishes a requested ordinary rating using the production progression. */
public final class AbilityRatingFixture {
    final RatingProgression progression = new RatingProgression(0);
    final RatingLedger ledger = new RatingLedger(progression);

    public AbilityRatingFixture(int points) {
        progression.record(0, points * UNITS_PER_POINT);
        progression.maintain(10, false);
    }

    public AbilityLock lock(long tick, long id, Ability ability, boolean cooldownReady) {
        return progression.tryLockAbility(tick, id, ability.permission(), ability.cost(), cooldownReady);
    }

    public boolean settle(long tick, AbilityLock lock, int cost) {
        return progression.settleAbility(tick, lock, cost, false);
    }

    public double score() { return ledger.score(); }
}
