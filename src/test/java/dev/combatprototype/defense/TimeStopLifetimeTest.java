package dev.combatprototype.defense;

import dev.combatprototype.ultimate.BodyslamTimeline;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TimeStopLifetimeTest {
    @Test void oldNaturalAndFirstAttackDeadlinesRemainExclusiveAndNeverRefresh() {
        var natural = new TimeStopLifetime(10, 180, 10);
        assertFalse(natural.activeAt(9));
        assertEquals(180, natural.remainingTicks(10));
        assertTrue(natural.activeAt(189));
        assertFalse(natural.activeAt(190));
        var attacked = new TimeStopLifetime(0, 180, 10);
        attacked.effectiveAttack(20);
        attacked.effectiveAttack(25);
        assertEquals(1, attacked.remainingTicks(29));
        assertFalse(attacked.activeAt(30));
        assertFalse(attacked.beginPerformance(30, UUID.randomUUID(), 50));
    }

    @Test void onlyOneInstanceCanHoldTheLifetimeAndBothBranchesCanExtendIt() {
        for (int duration : new int[] {16, 50, 100}) {
            var lifetime = new TimeStopLifetime(0, 180, 10);
            lifetime.effectiveAttack(165);
            UUID instance = UUID.randomUUID();
            assertTrue(lifetime.beginPerformance(174, instance, duration));
            assertFalse(lifetime.activeAt(173));
            assertTrue(lifetime.ownsPerformance(instance));
            assertFalse(lifetime.ownsPerformance(UUID.randomUUID()));
            assertFalse(lifetime.beginPerformance(174, instance, duration));
            assertFalse(lifetime.beginPerformance(174, UUID.randomUUID(), duration));
            lifetime.effectiveAttack(175);
            assertTrue(lifetime.activeAt(180));
            assertEquals(duration, lifetime.remainingTicks(174));
            assertTrue(lifetime.activeAt(174 + duration));
            assertFalse(lifetime.activeAt(175 + duration));
            lifetime.stop();
            assertFalse(lifetime.activeAt(174 + duration));
        }
    }

    @Test void returningLeaseRestoresOriginalTimeOrEndsImmediatelyIfExpired() {
        var id=UUID.randomUUID(); var early=new TimeStopLifetime(0,180,10);
        assertTrue(early.beginPerformance(40,id,50)); assertFalse(early.release(UUID.randomUUID()));
        assertTrue(early.release(id)); assertEquals(130,early.remainingTicks(50));
        var hit=new TimeStopLifetime(0,180,10); assertTrue(hit.beginPerformance(40,id,50));
        hit.effectiveAttack(43); hit.effectiveAttack(49); assertTrue(hit.activeAt(54)); assertTrue(hit.release(id)); assertFalse(hit.activeAt(54));
        var natural=new TimeStopLifetime(0,180,10); assertTrue(natural.beginPerformance(177,id,16));
        assertTrue(natural.activeAt(193)); assertTrue(natural.release(id)); assertFalse(natural.activeAt(193));
    }
    @Test void approachNeverExtendsButVerifiedSuperGripHasOneFiniteImpactTick() {
        var id=UUID.randomUUID(); var late=new TimeStopLifetime(0,180,10);
        assertTrue(late.beginApproach(173,id,28)); assertFalse(late.activeAt(180)); assertFalse(late.awaitSuperBranch(201,id,BodyslamTimeline.A));
        var superStop=new TimeStopLifetime(0,180,10); assertTrue(superStop.beginApproach(100,id,28));
        assertFalse(superStop.awaitSuperBranch(127,id,BodyslamTimeline.A)); assertTrue(superStop.awaitSuperBranch(128,id,BodyslamTimeline.A));
        assertFalse(superStop.commitSuperBranch(147,id,BodyslamTimeline.A)); assertTrue(superStop.commitSuperBranch(148,id,BodyslamTimeline.A));
        assertFalse(superStop.commitSuperBranch(148,id,BodyslamTimeline.A)); superStop.effectiveAttack(150);
        assertTrue(superStop.activeAt(253)); assertFalse(superStop.activeAt(254)); assertTrue(superStop.release(id)); assertFalse(superStop.activeAt(253));
    }
    @Test void hardTimeoutAndBadOrOverflowingDurationsCannotLeaveAHold() {
        var lifetime = new TimeStopLifetime(0, 180, 10);
        assertFalse(lifetime.beginPerformance(120, null, 50));
        assertFalse(lifetime.beginPerformance(120, UUID.randomUUID(), 0));
        assertFalse(lifetime.beginPerformance(120, UUID.randomUUID(), 101));
        assertFalse(lifetime.hasPerformance());
        assertTrue(lifetime.beginPerformance(120, UUID.randomUUID(), 100));
        assertTrue(lifetime.activeAt(220));
        assertFalse(lifetime.activeAt(221));
        var overflow = new TimeStopLifetime(Long.MAX_VALUE - 10, 180, 10);
        assertFalse(overflow.beginPerformance(Long.MAX_VALUE - 5, UUID.randomUUID(), 50));
        assertFalse(overflow.hasPerformance());
    }
}
