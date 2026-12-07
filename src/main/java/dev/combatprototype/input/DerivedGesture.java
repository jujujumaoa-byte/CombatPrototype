package dev.combatprototype.input;

import dev.combatprototype.ability.Ability;
import dev.combatprototype.rating.RatingRank;

/** Input matrix shared by direct and state-owned gestures. */
public final class DerivedGesture {
    public static final long TICK_NANOS = 50_000_000L;
    public static final long ULTIMATE_HOLD_NANOS = 5 * TICK_NANOS;

    public enum Hand { EMPTY, SWORD, OTHER }
    public enum Kind { ATTACK, BACK, ULTIMATE }

    public static Ability select(RatingRank rank, Hand hand, Kind kind) {
        if (hand == Hand.OTHER) return null;
        boolean sword = hand == Hand.SWORD;
        if (kind == Kind.ULTIMATE) return rank == RatingRank.SSS ? (sword ? Ability.DIMENSION_CUT : Ability.BODYSLAM) : null;
        if (rank.permits(RatingRank.Permission.SMALL_DERIVATION)) {
            return kind == Kind.ATTACK ? (sword ? Ability.SMALL_SUSANOO : Ability.PHASE_JAB)
                    : (sword ? Ability.SMALL_SWORD_DANCE : Ability.VOID_DOMAIN);
        }
        if (rank.permits(RatingRank.Permission.LARGE_DERIVATION)) {
            return kind == Kind.ATTACK ? (sword ? Ability.LARGE_SUSANOO : Ability.TRIPLE_GRAB)
                    : (sword ? Ability.LARGE_SWORD_DANCE : Ability.GARDEN_DOMAIN);
        }
        return null;
    }

    public static boolean withinBackWindow(long elapsedNanos, int ticks) {
        return elapsedNanos >= 0 && elapsedNanos <= ticks * TICK_NANOS;
    }

    private DerivedGesture() {}
}
