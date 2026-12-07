package dev.combatprototype.latency;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EligibilityTimelineTest {
    @Test void unknownHistoryDoesNotAuthorizeHistoricalInput() {
        var timeline = new EligibilityTimeline(100);
        assertFalse(timeline.eligibleAt(100, 100));
    }

    @Test void aFloorSampleCoversOnlyFollowingKnownTime() {
        var timeline = new EligibilityTimeline(100);
        timeline.observe(100, true);
        assertFalse(timeline.eligibleAt(99, 110));
        assertTrue(timeline.eligibleAt(100, 110));
        assertTrue(timeline.eligibleAt(105, 110));
    }

    @Test void earlierIneligibilityCannotBeOverwrittenWithinTheSameTick() {
        var timeline = new EligibilityTimeline(100);
        timeline.observe(100, false);
        timeline.observe(100, true);
        assertFalse(timeline.eligibleAt(100, 100));
    }

    @Test void laterIneligibilityInvalidatesAnEarlierPositiveSampleInTheSameTick() {
        var timeline = new EligibilityTimeline(100);
        timeline.observe(100, true);
        timeline.observe(100, false);
        timeline.observe(100, true);
        assertFalse(timeline.eligibleAt(100, 100));
    }

    @Test void eligibilityCanResumeOnANewTickWithoutRepairingTheEarlierOne() {
        var timeline = new EligibilityTimeline(100);
        timeline.observe(100, false);
        timeline.observe(102, true);
        assertFalse(timeline.eligibleAt(100, 102));
        assertFalse(timeline.eligibleAt(101, 102));
        assertTrue(timeline.eligibleAt(102, 102));
    }

    @Test void retentionIsInclusiveAndFutureInputIsUnknown() {
        var timeline = new EligibilityTimeline(100);
        timeline.observe(0, true);
        assertTrue(timeline.eligibleAt(0, 100));
        assertFalse(timeline.eligibleAt(0, 101));
        assertFalse(timeline.eligibleAt(102, 101));
    }

    @Test void manyTicksAndManySameTickObservationsRemainBounded() {
        var timeline = new EligibilityTimeline(100);
        for (int tick = 0; tick <= 1000; tick++) {
            timeline.observe(tick, true);
            timeline.observe(tick, true);
        }
        assertTrue(timeline.sampleCount() <= 102);
        assertTrue(timeline.eligibleAt(900, 1000));
        assertFalse(timeline.eligibleAt(899, 1000));
    }

    @Test void pruningKeepsOneSparseFloorAnchorWithinTheQueryRetention() {
        var timeline = new EligibilityTimeline(100);
        timeline.observe(0, true);
        timeline.prune(500);
        assertTrue(timeline.eligibleAt(400, 500));
        assertFalse(timeline.eligibleAt(399, 500));
        assertEquals(1, timeline.sampleCount());
    }

    @Test void backwardsAndNegativeObservationsCannotRewriteKnownHistory() {
        var timeline = new EligibilityTimeline(100);
        timeline.observe(100, false);
        assertFalse(timeline.observe(99, true));
        assertFalse(timeline.observe(-1, true));
        assertFalse(timeline.eligibleAt(100, 99));
        assertFalse(timeline.eligibleAt(-1, 100));
        assertFalse(timeline.eligibleAt(100, 100));
    }

    @Test void clearingMakesOldInputUnknownEvenAfterTheNextObservation() {
        var timeline = new EligibilityTimeline(100);
        timeline.observe(100, true);
        timeline.clear();
        assertFalse(timeline.eligibleAt(100, 110));
        timeline.observe(110, true);
        assertFalse(timeline.eligibleAt(100, 110));
        assertTrue(timeline.eligibleAt(110, 110));
    }

    @Test void longMaximumAndZeroDoNotOverflowRetentionArithmetic() {
        var timeline = new EligibilityTimeline(100);
        timeline.observe(0, true);
        timeline.observe(Long.MAX_VALUE - 100, true);
        timeline.observe(Long.MAX_VALUE, true);
        assertTrue(timeline.eligibleAt(Long.MAX_VALUE - 100, Long.MAX_VALUE));
        assertFalse(timeline.eligibleAt(Long.MAX_VALUE - 101, Long.MAX_VALUE));
        assertFalse(timeline.eligibleAt(0, Long.MAX_VALUE));
    }

    @Test void retentionMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new EligibilityTimeline(0));
        assertThrows(IllegalArgumentException.class, () -> new EligibilityTimeline(-1));
    }
}
