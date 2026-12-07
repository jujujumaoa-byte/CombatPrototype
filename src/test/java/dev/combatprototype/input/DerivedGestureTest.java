package dev.combatprototype.input;

import dev.combatprototype.ability.Ability;
import dev.combatprototype.input.DerivedGesture.Hand;
import dev.combatprototype.input.DerivedGesture.Kind;
import dev.combatprototype.rating.RatingRank;
import java.util.Arrays;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class DerivedGestureTest {
    private static final long START = 1_000_000_000L;
    private static final long BACK_WINDOW = 300_000_000L;
    private static final long ULTIMATE_MIN = DerivedGesture.ULTIMATE_HOLD_NANOS;
    private static final long ULTIMATE_MAX = 2_000_000_000L;
    private static final Predicate<Ability> VOID_ONLY = Ability.VOID_DOMAIN::equals;
    private static final Predicate<Ability> BODYSLAM_ONLY = Ability.BODYSLAM::equals;

    @ParameterizedTest(name = "{0}, {1}, {2} -> {3}")
    @MethodSource("gestureMatrix")
    void selectsOnlyTheAssignedAbility(RatingRank rank, Hand hand, Kind kind, Ability expected) {
        assertEquals(expected, DerivedGesture.select(rank, hand, kind));
    }

    private static Stream<Arguments> gestureMatrix() {
        return Arrays.stream(RatingRank.values()).flatMap(rank -> Arrays.stream(Hand.values())
                .flatMap(hand -> Arrays.stream(Kind.values())
                        .map(kind -> Arguments.of(rank, hand, kind, expected(rank, hand, kind)))));
    }

    private static Ability expected(RatingRank rank, Hand hand, Kind kind) {
        return switch (hand) {
            case OTHER -> null;
            case EMPTY -> switch (rank) {
                case NONE, D, C, B -> null;
                case A -> switch (kind) {
                    case ATTACK -> Ability.PHASE_JAB;
                    case BACK -> Ability.VOID_DOMAIN;
                    case ULTIMATE -> null;
                };
                case S, SS, SSS -> switch (kind) {
                    case ATTACK -> Ability.TRIPLE_GRAB;
                    case BACK -> Ability.GARDEN_DOMAIN;
                    case ULTIMATE -> rank == RatingRank.SSS ? Ability.BODYSLAM : null;
                };
            };
            case SWORD -> switch (rank) {
                case NONE, D, C, B -> null;
                case A -> switch (kind) {
                    case ATTACK -> Ability.SMALL_SUSANOO;
                    case BACK -> Ability.SMALL_SWORD_DANCE;
                    case ULTIMATE -> null;
                };
                case S, SS, SSS -> switch (kind) {
                    case ATTACK -> Ability.LARGE_SUSANOO;
                    case BACK -> Ability.LARGE_SWORD_DANCE;
                    case ULTIMATE -> rank == RatingRank.SSS ? Ability.DIMENSION_CUT : null;
                };
            };
        };
    }

    @ParameterizedTest
    @CsvSource({"-1,6,false", "0,6,true", "300000000,6,true", "300000001,6,false",
            "350000000,6,false", "350000000,7,true", "350000001,7,false"})
    void backWindowUsesInclusiveConfiguredRealTime(long elapsed, int ticks, boolean accepted) {
        assertEquals(accepted, DerivedGesture.withinBackWindow(elapsed, ticks));
    }

    @Test
    void backRequiresReleaseAndOnePairCannotFireTwice() {
        var sequence = new DerivedInputSequence<Ability>();
        assertNull(sequence.tap(10, START, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertNull(sequence.tap(10, START + 1, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertNull(sequence.tap(11, START + 2, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertFalse(sequence.release(11, START + 3));
        assertFalse(sequence.release(10, START - 1));
        assertTrue(sequence.release(10, START + 4));
        assertFalse(sequence.release(10, START + 5));
        assertNull(sequence.tap(9, START + 6, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertNull(sequence.tap(10, START + 7, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertEquals(Ability.VOID_DOMAIN,
                sequence.tap(12, START + BACK_WINDOW, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertTrue(sequence.release(12, START + BACK_WINDOW + 1));
        assertNull(sequence.tap(12, START + BACK_WINDOW + 2, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertNull(sequence.tap(13, START + BACK_WINDOW + 3, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
    }

    @Test
    void lateSecondBackStartsAFreshPairInsteadOfCompletingTheExpiredOne() {
        var sequence = new DerivedInputSequence<Ability>();
        assertNull(sequence.tap(1, START, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertTrue(sequence.release(1, START + 1));
        long late = START + BACK_WINDOW + 1;
        assertNull(sequence.tap(2, late, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertTrue(sequence.release(2, late + 1));
        assertEquals(Ability.VOID_DOMAIN, sequence.tap(3, late + 2, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 9})
    void backRejectsSecondPressWithReceiptBeforeRelease(long secondElapsed) {
        var sequence = new DerivedInputSequence<Ability>();
        assertNull(sequence.tap(1, START, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertTrue(sequence.release(1, START + 10));
        assertNull(sequence.tap(2, START + secondElapsed, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void backKeepsTheFirstIntentOnlyIfStillAuthorized(boolean oldIntentAllowed) {
        var sequence = new DerivedInputSequence<Ability>();
        assertNull(sequence.tap(1, START, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertTrue(sequence.release(1, START + 1));
        assertEquals(oldIntentAllowed ? Ability.VOID_DOMAIN : null,
                sequence.tap(2, START + 2, BACK_WINDOW, Ability.GARDEN_DOMAIN,
                        oldIntentAllowed ? VOID_ONLY : Ability.GARDEN_DOMAIN::equals));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void backCannotReuseAnInvalidatedOrCanceledFirstPress(boolean cancel) {
        var sequence = new DerivedInputSequence<Ability>();
        assertNull(sequence.tap(1, START, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertTrue(sequence.release(1, START + 1));
        if (cancel) sequence.cancel(1);
        else sequence.invalidate(VOID_ONLY);
        assertNull(sequence.tap(1, START + 2, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
        assertNull(sequence.tap(2, START + 3, BACK_WINDOW, Ability.VOID_DOMAIN, VOID_ONLY));
    }

    @Test
    void ultimateCompletesAtFiveTicksOnlyOnceWithTheMatchingToken() {
        assertEquals(250_000_000L, ULTIMATE_MIN);
        var sequence = new DerivedInputSequence<Ability>();
        assertTrue(sequence.hold(8, START, Ability.BODYSLAM));
        assertFalse(sequence.hold(8, START + 1, Ability.BODYSLAM));
        assertFalse(sequence.hold(9, START + 2, Ability.BODYSLAM));
        sequence.cancel(7);
        assertFalse(sequence.release(7, START + 3));
        assertNull(sequence.complete(7, START + ULTIMATE_MIN, ULTIMATE_MIN, ULTIMATE_MAX, BODYSLAM_ONLY));
        assertNull(sequence.complete(9, START + ULTIMATE_MIN, ULTIMATE_MIN, ULTIMATE_MAX, BODYSLAM_ONLY));
        assertEquals(Ability.BODYSLAM, sequence.complete(8, START + ULTIMATE_MIN, ULTIMATE_MIN, ULTIMATE_MAX, BODYSLAM_ONLY));
        assertNull(sequence.complete(8, START + ULTIMATE_MIN + 1, ULTIMATE_MIN, ULTIMATE_MAX, BODYSLAM_ONLY));
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 249_999_999L, 2_000_000_001L})
    void ultimateRejectsStaleEarlyAndExpiredReceiptsWithoutAllowingRetry(long elapsed) {
        var sequence = new DerivedInputSequence<Ability>();
        assertTrue(sequence.hold(1, START, Ability.BODYSLAM));
        assertNull(sequence.complete(1, START + elapsed, ULTIMATE_MIN, ULTIMATE_MAX, BODYSLAM_ONLY));
        assertNull(sequence.complete(1, START + ULTIMATE_MIN, ULTIMATE_MIN, ULTIMATE_MAX, BODYSLAM_ONLY));
    }

    @ParameterizedTest
    @ValueSource(strings = {"release", "cancel", "invalidate", "ineligible"})
    void ultimateNeedsAnUninterruptedEligibleHold(String interruption) {
        var sequence = new DerivedInputSequence<Ability>();
        assertTrue(sequence.hold(1, START, Ability.BODYSLAM));
        switch (interruption) {
            case "release" -> assertTrue(sequence.release(1, START + 1));
            case "cancel" -> sequence.cancel(1);
            case "invalidate" -> sequence.invalidate(BODYSLAM_ONLY);
            case "ineligible" -> { }
            default -> fail("Unknown interruption: " + interruption);
        }
        Predicate<Ability> eligible = interruption.equals("ineligible") ? ability -> false : BODYSLAM_ONLY;
        assertNull(sequence.complete(1, START + ULTIMATE_MIN, ULTIMATE_MIN, ULTIMATE_MAX, eligible));
        assertNull(sequence.complete(1, START + ULTIMATE_MIN + 1, ULTIMATE_MIN, ULTIMATE_MAX, BODYSLAM_ONLY));
    }
}
