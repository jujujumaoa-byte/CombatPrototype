package dev.combatprototype.latency;

import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DamageLedgerTest {
    @Test void committedProofRejectsReservationsAbortsForgedCopiesAndClearedHistory() {
        var ledger = new DamageLedger<String>(100, 10);
        var hit = ledger.record(10, 5, false, "owned hit");
        assertFalse(ledger.isCommitted(hit));
        var pending = ledger.reserve(hit);
        assertFalse(ledger.isCommitted(hit));
        assertTrue(ledger.abort(pending));
        assertFalse(ledger.isCommitted(hit));
        assertTrue(ledger.commit(ledger.reserve(hit)));
        assertTrue(ledger.isCommitted(hit));
        assertFalse(ledger.isCommitted(new DamageLedger.Hit<>(hit.id(), hit.tick(), hit.healthLoss(), hit.fall(), hit.context())));
        assertFalse(new DamageLedger<String>(100, 10).isCommitted(hit));
        ledger.clear();
        assertFalse(ledger.isCommitted(hit));
    }

    @Test void nestedCompletionOrderDoesNotChangeFirstActualDamageOrder() {
        var ledger = new DamageLedger<String>(100, 10);
        var outerWrite = ledger.allocateId();
        var innerWrite = ledger.allocateId();
        var inner = ledger.recordAllocated(innerWrite, 10, 7, false, "inner Post damage");
        var outer = ledger.recordAllocated(outerWrite, 10, 5, false, "outer actual write");
        assertEquals(java.util.List.of(outer, inner), ledger.hits());
        assertEquals(java.util.List.of(outer, inner), ledger.eligible(10, 10, 20, 40));
        assertNull(ledger.recordAllocated(outerWrite, 10, 5, false, "duplicate"));
    }

    @Test void allocatedIdsCannotCrossLedgerOrLifecycleAndCapacityKeepsNewestActualWrites() {
        var first = new DamageLedger<String>(100, 1);
        var second = new DamageLedger<String>(100, 1);
        var allocation = first.allocateId();
        assertNull(second.recordAllocated(allocation, 10, 1, false, "wrong owner"));
        var later = first.record(10, 2, false, "later actual write");
        first.recordAllocated(allocation, 10, 1, false, "outer finishes late");
        assertEquals(java.util.List.of(later), first.hits());
        var pending = first.allocateId();
        first.clear();
        assertNull(first.recordAllocated(pending, 10, 1, false, "old epoch"));
    }

    @Test void earliestImpactAfterPressWinsAndPreservesSourceAssociation() {
        var ledger = new DamageLedger<String>(100, 256);
        ledger.record(99, 1, false, "too early");
        var first = ledger.record(100, 4, false, "first source");
        var second = ledger.record(100, 0, true, "absorbed landing");
        var third = ledger.record(104, 8, false, "third source");
        var hits = ledger.eligible(100, 110, 20, 40);
        assertEquals(3, hits.size());
        assertSame(first, hits.get(0));
        assertSame(second, hits.get(1));
        assertSame(third, hits.get(2));
        assertEquals("first source", first.context());
        assertTrue(second.fall());
    }

    @Test void allWindowAndLateBoundsAreInclusive() {
        var ledger = new DamageLedger<String>(100, 10);
        var zero = ledger.record(100, 1, false, "zero");
        var twenty = ledger.record(120, 2, false, "twenty");
        ledger.record(121, 3, false, "too late");
        assertEquals(java.util.List.of(zero, twenty), ledger.eligible(100, 140, 20, 40));
        assertTrue(ledger.eligible(100, 141, 20, 40).isEmpty());
    }

    @Test void reservationsHideEntriesDuringReentrantSelectionAndCommitOnlyOnce() {
        var ledger = new DamageLedger<String>(100, 10);
        var hit = ledger.record(10, 4, false, "source");
        var reservation = ledger.reserve(hit);
        assertNotNull(reservation);
        assertSame(hit, reservation.hit());
        assertNull(ledger.reserve(hit));
        assertTrue(ledger.eligible(10, 10, 20, 40).isEmpty());
        assertTrue(ledger.commit(reservation));
        assertFalse(ledger.commit(reservation));
        assertFalse(ledger.abort(reservation));
        assertNull(ledger.reserve(hit));
        assertTrue(ledger.eligible(10, 10, 20, 40).isEmpty());
        assertEquals(1, ledger.hits().size());
    }

    @Test void failedProviderCanAbortWithoutMakingStaleClaimsValid() {
        var ledger = new DamageLedger<String>(100, 10);
        var hit = ledger.record(10, 4, false, "source");
        var stale = ledger.reserve(hit);
        assertTrue(ledger.abort(stale));
        var fresh = ledger.reserve(hit);
        assertNotNull(fresh);
        assertFalse(ledger.commit(stale));
        assertFalse(ledger.abort(stale));
        assertTrue(ledger.commit(fresh));
    }

    @Test void constructingAnEqualHitCannotForgeAReservation() {
        var ledger = new DamageLedger<String>(100, 10);
        var hit = ledger.record(10, 4, false, "source");
        var forged = new DamageLedger.Hit<>(hit.id(), hit.tick(), hit.healthLoss(), hit.fall(), hit.context());
        assertEquals(hit, forged);
        assertNull(ledger.reserve(forged));
        assertNotNull(ledger.reserve(hit));
    }

    @Test void playerAndConnectionLedgersCannotShareClaimsEvenWithEqualIds() {
        var first = new DamageLedger<String>(100, 10);
        var second = new DamageLedger<String>(100, 10);
        var a = first.record(10, 4, false, "source");
        var b = second.record(10, 4, false, "source");
        assertEquals(a, b);
        assertNull(second.reserve(a));
        var reservation = first.reserve(a);
        assertFalse(second.commit(reservation));
        assertFalse(second.abort(reservation));
        assertTrue(first.commit(reservation));
    }

    @Test void expirationHasAnInclusiveRetentionBoundaryAndInvalidatesClaims() {
        var ledger = new DamageLedger<String>(100, 10);
        var hit = ledger.record(10, 4, false, "source");
        var reservation = ledger.reserve(hit);
        ledger.prune(110);
        assertEquals(1, ledger.hits().size());
        ledger.prune(111);
        assertTrue(ledger.hits().isEmpty());
        assertFalse(ledger.commit(reservation));
        assertFalse(ledger.abort(reservation));
    }

    @Test void capacityIncludesConsumedAndReservedEntriesAndNeverGrowsUnbounded() {
        var ledger = new DamageLedger<String>(100, 2);
        var first = ledger.record(10, 1, false, "first");
        assertTrue(ledger.commit(ledger.reserve(first)));
        var second = ledger.record(11, 1, false, "second");
        var pending = ledger.reserve(second);
        var third = ledger.record(12, 1, false, "third");
        assertEquals(java.util.List.of(second, third), ledger.hits());
        var fourth = ledger.record(13, 1, false, "fourth");
        assertEquals(java.util.List.of(third, fourth), ledger.hits());
        assertFalse(ledger.commit(pending));
        assertNull(ledger.reserve(first));
    }

    @Test void pendingTransactionCannotReenterByShoppingAnotherDamageId() {
        var ledger = new DamageLedger<String>(100, 10);
        var first = ledger.record(10, 1, false, "first");
        var second = ledger.record(10, 1, false, "second");
        var pending = ledger.reserve(first);
        assertNull(ledger.reserve(second));
        assertTrue(ledger.eligible(10, 10, 20, 40).isEmpty());
        assertTrue(ledger.abort(pending));
        assertNotNull(ledger.reserve(second));
    }

    @Test void clearKeepsIdsUniqueAndInvalidatesOutstandingClaims() {
        var ledger = new DamageLedger<String>(100, 10);
        var old = ledger.record(10, 1, false, "old");
        var claim = ledger.reserve(old);
        ledger.clear();
        var next = ledger.record(10, 1, false, "new");
        assertTrue(next.id() > old.id());
        assertFalse(ledger.commit(claim));
        assertFalse(ledger.abort(claim));
        assertNull(ledger.reserve(old));
    }

    @Test void snapshotsAreUnmodifiableAndIndependentFromLaterRecords() {
        var ledger = new DamageLedger<String>(100, 10);
        ledger.record(10, 1, false, "first");
        var snapshot = ledger.hits();
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
        ledger.record(11, 1, false, "second");
        assertEquals(1, snapshot.size());
        assertEquals(2, ledger.hits().size());
    }

    @Test void malformedNumbersCannotEnterTheJournalOrSelectCandidates() {
        var ledger = new DamageLedger<String>(100, 10);
        assertNull(ledger.record(-1, 1, false, "negative tick"));
        assertNull(ledger.record(0, -1, false, "negative loss"));
        assertNull(ledger.record(0, Double.NaN, false, "nan"));
        assertNull(ledger.record(0, Double.POSITIVE_INFINITY, false, "infinity"));
        assertNull(ledger.record(0, Double.NEGATIVE_INFINITY, false, "negative infinity"));
        assertThrows(NullPointerException.class, () -> ledger.record(0, 1, false, null));
        assertTrue(ledger.hits().isEmpty());
        assertTrue(ledger.eligible(-1, 0, 20, 40).isEmpty());
        assertTrue(ledger.eligible(10, 9, 20, 40).isEmpty());
        assertTrue(ledger.eligible(0, 0, -1, 40).isEmpty());
        assertTrue(ledger.eligible(0, 0, 20, -1).isEmpty());
        assertNull(ledger.reserve(null));
        assertFalse(ledger.commit(null));
        assertFalse(ledger.abort(null));
    }

    @Test void backwardsClockCannotReinsertOldDamageOrReopenExpiredHistory() {
        var ledger = new DamageLedger<String>(100, 10);
        var hit = ledger.record(100, 1, false, "source");
        ledger.prune(110);
        assertNull(ledger.record(109, 1, false, "backwards"));
        assertTrue(ledger.eligible(100, 109, 20, 40).isEmpty());
        assertEquals(java.util.List.of(hit), ledger.hits());
        ledger.clear();
        assertNull(ledger.record(109, 1, false, "backwards after clear"));
    }

    @Test void maximumTickAndLongDistanceCannotOverflowSelectionOrExpiration() {
        var ledger = new DamageLedger<String>(100, 10);
        ledger.record(0, 1, false, "ancient");
        var end = ledger.record(Long.MAX_VALUE, 1, false, "end");
        assertEquals(java.util.List.of(end), ledger.eligible(Long.MAX_VALUE, Long.MAX_VALUE, 20, 40));
        assertTrue(ledger.eligible(0, Long.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE).isEmpty());
        assertEquals(java.util.List.of(end), ledger.hits());
    }

    @Test void exhaustedIdsAreRejectedInsteadOfWrappingAndCannotResetOnClear() throws Exception {
        var ledger = new DamageLedger<String>(100, 10);
        Field sequence = DamageLedger.class.getDeclaredField("sequence");
        sequence.setAccessible(true);
        sequence.setLong(ledger, Long.MAX_VALUE - 1);
        assertEquals(Long.MAX_VALUE, ledger.record(0, 1, false, "last").id());
        assertNull(ledger.record(1, 1, false, "overflow"));
        ledger.clear();
        assertNull(ledger.record(1, 1, false, "overflow after clear"));
    }

    @Test void invalidLimitsAreRejectedImmediately() {
        assertThrows(IllegalArgumentException.class, () -> new DamageLedger<>(0, 1));
        assertThrows(IllegalArgumentException.class, () -> new DamageLedger<>(1, 0));
        assertThrows(IllegalArgumentException.class, () -> new DamageLedger<>(-1, 1));
    }
}
