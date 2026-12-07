package dev.combatprototype.latency;

import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InputClockTest {
    private static InputClock aligned() {
        InputClock clock = new InputClock(7);
        long nonce = clock.issueProbe(100);
        assertTrue(clock.acceptReply(7, nonce, 102, 104, 100));
        return clock;
    }

    @Test void epochMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new InputClock(0));
        assertThrows(IllegalArgumentException.class, () -> new InputClock(-1));
    }

    @Test void noMappingBeforeTheRealReply() {
        InputClock clock = new InputClock(7);
        clock.issueProbe(100);
        assertFalse(clock.ready());
        assertTrue(clock.map(7, 100, 100, 40, 2).isEmpty());
    }

    @Test void serverRoundTripMidpointProducesTheOffset() {
        InputClock clock = new InputClock(7);
        long nonce = clock.issueProbe(100);
        assertTrue(clock.acceptReply(7, nonce, 500, 108, 100));
        assertEquals(OptionalLong.of(114), clock.map(7, 510, 114, 40, 2));
    }

    @Test void oddRoundTripRoundsMidpointDownConservatively() {
        InputClock clock = new InputClock(7);
        long nonce = clock.issueProbe(100);
        assertTrue(clock.acceptReply(7, nonce, 500, 105, 100));
        assertEquals(OptionalLong.of(108), clock.map(7, 506, 108, 40, 2));
    }

    @Test void lowTpsUsesActualGameTicksWithoutMillisecondsOrNominalTickLength() {
        InputClock clock = new InputClock(7);
        // Even if four ticks take seconds in a stalled server, the observed RTT is four ticks.
        long nonce = clock.issueProbe(500);
        assertTrue(clock.acceptReply(7, nonce, 800, 504, 4));
        assertEquals(OptionalLong.of(503), clock.map(7, 801, 505, 2, 0));
        assertTrue(clock.map(7, 801, 506, 2, 0).isEmpty());
    }

    @Test void lateAndFutureBoundsAreInclusiveWithoutExtendingThem() {
        InputClock clock = aligned();
        assertEquals(OptionalLong.of(160), clock.map(7, 160, 200, 40, 2));
        assertTrue(clock.map(7, 159, 200, 40, 2).isEmpty());
        assertEquals(OptionalLong.of(200), clock.map(7, 200, 200, 40, 2));
        assertEquals(OptionalLong.of(200), clock.map(7, 202, 200, 40, 2));
        assertTrue(clock.map(7, 203, 200, 40, 2).isEmpty());
    }

    @Test void zeroToleranceMeansReceiptOrPastOnly() {
        InputClock clock = aligned();
        assertEquals(OptionalLong.of(200), clock.map(7, 200, 200, 0, 0));
        assertTrue(clock.map(7, 199, 200, 0, 0).isEmpty());
        assertTrue(clock.map(7, 201, 200, 0, 0).isEmpty());
    }

    @Test void epochSeparatesReusedNonceValuesAfterReset() {
        InputClock old = aligned();
        InputClock replacement = new InputClock(8);
        long nonce = replacement.issueProbe(200);
        assertFalse(replacement.acceptReply(7, nonce, 200, 200, 100));
        assertFalse(replacement.ready());
        assertTrue(replacement.acceptReply(8, nonce, 200, 200, 100));
        assertTrue(replacement.map(old.epoch(), 200, 200, 40, 2).isEmpty());
    }

    @Test void inputCannotPredateTheFirstProbeOfItsEpochAndTheExactBoundaryIsValid() {
        InputClock clock = aligned();
        assertEquals(OptionalLong.of(100), clock.map(7, 100, 104, 40, 2));
        assertTrue(clock.map(7, 99, 104, 40, 2).isEmpty());
        // A later accepted sample does not move the epoch's lower boundary forward.
        assertTrue(clock.acceptReply(7, clock.issueProbe(106), 108, 110, 100));
        assertEquals(OptionalLong.of(100), clock.map(7, 100, 110, 40, 2));
    }

    @Test void nonceIsConsumedExactlyOnceAndUnknownNonceDoesNotCalibrate() {
        InputClock clock = new InputClock(7);
        long nonce = clock.issueProbe(100);
        assertFalse(clock.acceptReply(7, nonce + 1, 102, 104, 100));
        assertTrue(clock.acceptReply(7, nonce, 102, 104, 100));
        assertFalse(clock.acceptReply(7, nonce, 1, 104, 100));
        assertEquals(OptionalLong.of(105), clock.map(7, 105, 105, 40, 2));
    }

    @Test void multipleOutstandingProbesSupportHighRoundTripTime() {
        InputClock clock = new InputClock(7);
        long first = clock.issueProbe(100);
        long second = clock.issueProbe(110);
        assertTrue(clock.acceptReply(7, first, 110, 120, 100));
        assertTrue(clock.acceptReply(7, second, 120, 130, 100));
        assertEquals(OptionalLong.of(135), clock.map(7, 135, 135, 40, 2));
    }

    @Test void olderOutOfOrderSampleCannotReplaceNewerCalibration() {
        InputClock clock = new InputClock(7);
        long first = clock.issueProbe(100);
        long second = clock.issueProbe(110);
        assertTrue(clock.acceptReply(7, second, 120, 130, 100));
        assertFalse(clock.acceptReply(7, first, 999, 140, 100));
        assertEquals(OptionalLong.of(140), clock.map(7, 140, 140, 40, 2));
    }

    @Test void malformedReplyCannotBeRetriedUnderTheSameNonce() {
        InputClock clock = new InputClock(7);
        long nonce = clock.issueProbe(100);
        assertFalse(clock.acceptReply(7, nonce, -1, 104, 100));
        assertFalse(clock.acceptReply(7, nonce, 102, 104, 100));
        assertFalse(clock.ready());
    }

    @Test void roundTripLimitAndBackwardsReceiptAreEnforced() {
        InputClock clock = new InputClock(7);
        assertFalse(clock.acceptReply(7, clock.issueProbe(100), 100, 99, 100));
        assertFalse(clock.acceptReply(7, clock.issueProbe(100), 100, 201, 100));
        assertTrue(clock.acceptReply(7, clock.issueProbe(100), 150, 200, 100));
    }

    @Test void tickZeroAndZeroRoundTripAreValid() {
        InputClock clock = new InputClock(7);
        assertTrue(clock.acceptReply(7, clock.issueProbe(0), 0, 0, 0));
        assertEquals(OptionalLong.of(0), clock.map(7, 0, 0, 0, 0));
    }

    @Test void midpointAndWindowsRemainSafeNearLongMaximum() {
        InputClock clock = new InputClock(7);
        clock.issueProbe(Long.MAX_VALUE - 50);
        long nonce = clock.issueProbe(Long.MAX_VALUE - 10);
        assertTrue(clock.acceptReply(7, nonce, Long.MAX_VALUE - 8, Long.MAX_VALUE - 6, 100));
        assertEquals(OptionalLong.of(Long.MAX_VALUE), clock.map(7, Long.MAX_VALUE, Long.MAX_VALUE, 40, 2));
        assertEquals(OptionalLong.of(Long.MAX_VALUE - 40), clock.map(7, Long.MAX_VALUE - 40, Long.MAX_VALUE, 40, Long.MAX_VALUE));
    }

    @Test void positiveOffsetOverflowIsRejectedInsteadOfWrappingIntoHistory() {
        InputClock clock = new InputClock(7);
        long nonce = clock.issueProbe(Long.MAX_VALUE - 10);
        assertTrue(clock.acceptReply(7, nonce, 10, Long.MAX_VALUE - 6, 100));
        assertTrue(clock.map(7, 50, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE).isEmpty());
    }

    @Test void negativeMappedTickCannotEnterHistory() {
        InputClock clock = new InputClock(7);
        assertTrue(clock.acceptReply(7, clock.issueProbe(0), Long.MAX_VALUE, 0, 0));
        assertTrue(clock.map(7, 0, 0, Long.MAX_VALUE, Long.MAX_VALUE).isEmpty());
        assertEquals(OptionalLong.of(0), clock.map(7, Long.MAX_VALUE, 0, 0, 0));
    }

    @Test void pendingRequestsHaveABoundedMemoryAndEvictOnlyOldest() {
        InputClock clock = new InputClock(7);
        long oldest = clock.issueProbe(0);
        long newest = 0;
        for (int i = 1; i <= 128; i++) newest = clock.issueProbe(i);
        assertFalse(clock.acceptReply(7, oldest, 0, 128, 100));
        assertTrue(clock.acceptReply(7, newest, 128, 128, 100));
    }

    @Test void echoedServerBeaconUsesHalfRoundTripWithoutAClientClock() {
        InputClock clock = new InputClock(7);
        long nonce = clock.issueProbe(100);
        assertTrue(clock.acceptEchoReply(7, nonce, 100, 104, 100));
        // The latest beacon was sent at 104 and reached the client at estimated tick 106.
        // A client world clock reading 120, or jumping backwards to 100, is never transmitted.
        assertEquals(OptionalLong.of(106), clock.map(7, 104, 108, 40, 2));
    }

    @Test void slowServerProgressUsesBeaconsEvenWhileTheClientWouldTickTwiceAsFast() {
        InputClock clock = new InputClock(7);
        for (long serverTick = 100; serverTick <= 110; serverTick++) {
            long nonce = clock.issueProbe(serverTick);
            assertTrue(clock.acceptEchoReply(7, nonce, serverTick, serverTick + 2, 100));
            // One tick of outbound delay: this beacon represents the press at serverTick+1.
            // More client ticks between these samples cannot advance the beacon coordinate.
            assertEquals(OptionalLong.of(serverTick + 1), clock.map(7, serverTick, serverTick + 3, 40, 2));
        }
    }

    @Test void oneProbePerTickRetainsTheEntireSupportedHundredTickRoundTrip() {
        InputClock clock = new InputClock(7);
        long oldest = clock.issueProbe(100);
        for (long tick = 101; tick <= 200; tick++) clock.issueProbe(tick);
        assertTrue(clock.acceptEchoReply(7, oldest, 100, 200, 100));
        assertEquals(OptionalLong.of(200), clock.map(7, 150, 200, 40, 2));
    }

    @Test void wrongEchoCannotCalibrateAndConsumesOnlyItsMatchingNonce() {
        InputClock clock = new InputClock(7);
        long first = clock.issueProbe(100);
        long second = clock.issueProbe(101);
        assertFalse(clock.acceptEchoReply(7, first, 999, 104, 100));
        assertFalse(clock.acceptEchoReply(7, first, 100, 104, 100));
        assertFalse(clock.ready());
        assertTrue(clock.acceptEchoReply(7, second, 101, 105, 100));
        assertEquals(OptionalLong.of(107), clock.map(7, 105, 107, 40, 2));
    }

    @Test void wrongEpochCannotConsumeAnotherEpochsEchoNonce() {
        InputClock clock = new InputClock(7);
        long nonce = clock.issueProbe(100);
        assertFalse(clock.acceptEchoReply(8, nonce, 100, 104, 100));
        assertTrue(clock.acceptEchoReply(7, nonce, 100, 104, 100));
        assertFalse(clock.acceptEchoReply(7, nonce, 100, 104, 100));
    }

    @Test void echoRoundTripAtLimitIsAcceptedAndOneTickBeyondIsRejected() {
        InputClock clock = new InputClock(7);
        long first = clock.issueProbe(100);
        assertTrue(clock.acceptEchoReply(7, first, 100, 200, 100));
        long second = clock.issueProbe(201);
        assertFalse(clock.acceptEchoReply(7, second, 201, 302, 100));
        assertEquals(OptionalLong.of(302), clock.map(7, 252, 302, 40, 2));
    }

    @Test void invalidBoundsAndAClockBeforeCalibrationAreRejected() {
        InputClock clock = aligned();
        assertTrue(clock.map(7, -1, 104, 40, 2).isEmpty());
        assertTrue(clock.map(7, 104, 103, 40, 2).isEmpty());
        assertTrue(clock.map(7, 104, 104, -1, 2).isEmpty());
        assertTrue(clock.map(7, 104, 104, 40, -1).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> clock.issueProbe(-1));
    }

    @Test void rejectedNewSampleDoesNotDestroyThePreviousValidMapping() {
        InputClock clock = aligned();
        long nonce = clock.issueProbe(104);
        assertFalse(clock.acceptReply(7, nonce, 999, 205, 100));
        assertTrue(clock.ready());
        assertEquals(OptionalLong.of(205), clock.map(7, 205, 205, 40, 2));
    }
}
