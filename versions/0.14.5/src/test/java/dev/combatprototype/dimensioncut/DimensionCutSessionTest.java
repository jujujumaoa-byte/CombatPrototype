package dev.combatprototype.dimensioncut;

import dev.combatprototype.defense.TimeStopLifetime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class DimensionCutSessionTest {
    @ParameterizedTest @ValueSource(longs = {0, 38, 39})
    void ut01EarlyReleaseCancelsWithoutDamageOrHold(long now) {
        var stop = new TimeStopLifetime(0, 180, 10);
        var session = session(0);
        List<Float> damage = new ArrayList<>();
        assertEquals(DimensionCutSession.Branch.NONE, session.release(now, stop.activeAt(now), List.of("target"), Set.of()));
        assertEquals(DimensionCutSession.Stage.CANCELLED, session.stage());
        assertFalse(session.resolve(90, true, () -> true, target -> true, target -> damage.add(session.branch().damage(new dev.combatprototype.attack.PveDamage.Snapshot(1,15,6)))));
        assertTrue(damage.isEmpty());
        assertFalse(stop.hasPerformance());
        assertFalse(stop.activeAt(180));
    }

    @Test
    void ut02OnlyTheFirstFullTickIsPerfectAndResolvesOnlyAtTheEnd() {
        long released = 40;
        var session = session(0);
        UUID viewer = UUID.randomUUID();
        assertEquals(DimensionCutSession.Branch.PERFECT, session.release(released, true, List.of("target"), Set.of(viewer)));
        assertEquals(40, session.firstFullTick());
        assertEquals(115.5F, session.branch().damage(new dev.combatprototype.attack.PveDamage.Snapshot(1,15,6)));
        assertEquals(50, session.durationTicks());
        assertEquals(Set.of(viewer), session.audience());
        List<Float> damage = new ArrayList<>();
        assertFalse(session.resolve(released + 49, true, () -> true, target -> true, target -> damage.add(session.branch().damage(new dev.combatprototype.attack.PveDamage.Snapshot(1,15,6)))));
        assertTrue(damage.isEmpty());
        assertTrue(session.resolve(released + 50, true, () -> true, target -> true, target -> damage.add(session.branch().damage(new dev.combatprototype.attack.PveDamage.Snapshot(1,15,6)))));
        assertEquals(List.of(115.5F), damage);
        assertEquals(DimensionCutSession.Stage.COMPLETE, session.stage());
        assertTrue(session.audience().isEmpty());
        assertFalse(session.resolve(released + 50, true, () -> true, target -> true, target -> fail("Duplicate resolve")));
        assertEquals(DimensionCutSession.Branch.NONE, session.release(released + 50, true, List.of("target"), Set.of()));
    }

    @ParameterizedTest @ValueSource(longs = {41, 42, 60})
    void ut03LateFullReleaseIsNormalWithoutAnAudience(long released) {
        var session = session(0);
        assertEquals(DimensionCutSession.Branch.NORMAL, session.release(released, true, List.of("target"), Set.of(UUID.randomUUID())));
        assertEquals(69F, session.branch().damage(new dev.combatprototype.attack.PveDamage.Snapshot(1,15,6)));
        assertEquals(16, session.durationTicks());
        assertTrue(session.audience().isEmpty());
        List<Float> damage = new ArrayList<>();
        assertFalse(session.resolve(released + 15, true, () -> true, target -> true, target -> damage.add(69F)));
        assertTrue(session.resolve(released + 16, true, () -> true, target -> true, target -> damage.add(session.branch().damage(new dev.combatprototype.attack.PveDamage.Snapshot(1,15,6)))));
        assertEquals(List.of(69F), damage);
    }

    @Test void ut04RepeatedKeepAlivesNeverRefreshFirstFullTick() {
        var session = session(0);
        for (long now = 0; now <= 150; now++) {
            assertTrue(session.advance(now, true));
            assertTrue(session.advance(now, true));
            assertEquals(now >= 40 ? 40 : -1, session.firstFullTick());
        }
        assertEquals(DimensionCutSession.Branch.NORMAL, session.release(150, true, List.of(), Set.of()));
        assertEquals(40, session.firstFullTick());
    }

    @ParameterizedTest @ValueSource(longs = {0, 150})
    void ut05HoldingThroughNaturalExpiryCancelsFullAndIncompleteCharges(long chargeStarted) {
        var stop = new TimeStopLifetime(0, 180, 10);
        var session = session(chargeStarted);
        assertTrue(session.advance(179, stop.activeAt(179)));
        assertEquals(chargeStarted == 0 ? 40 : -1, session.firstFullTick());
        assertFalse(stop.hasPerformance());
        assertFalse(session.advance(180, stop.activeAt(180)));
        assertEquals(DimensionCutSession.Stage.CANCELLED, session.stage());
        assertFalse(session.resolve(230, true, () -> true, target -> true, target -> fail("Expired charge damage")));
    }

    @Test void ut06NaturalAndAttackDeadlineWinEvenWhenReleaseIsProcessedFirst() {
        var natural = new TimeStopLifetime(0, 180, 10);
        var session = session(60);
        assertEquals(DimensionCutSession.Branch.NONE, session.release(180, natural.activeAt(180), List.of("target"), Set.of()));
        assertFalse(natural.beginPerformance(180, UUID.randomUUID(), 50));

        var attacked = new TimeStopLifetime(0, 180, 10);
        attacked.effectiveAttack(110);
        session = session(0);
        assertEquals(DimensionCutSession.Branch.NONE, session.release(120, attacked.activeAt(120), List.of("target"), Set.of()));
        assertFalse(attacked.beginPerformance(120, UUID.randomUUID(), 50));
        assertFalse(session.resolve(90, true, () -> true, target -> true, target -> fail("Same-tick expiry damage")));
    }

    @Test void ut07PerfectAt175HoldsThrough180ResolvesAt225AndEndsWithoutATail() {
        var stop = new TimeStopLifetime(0, 180, 10);
        var session = session(135);
        UUID instance = UUID.randomUUID();
        assertEquals(DimensionCutSession.Branch.PERFECT, session.release(175, stop.activeAt(175), List.of("target"), Set.of()));
        assertTrue(stop.beginPerformance(175, instance, session.durationTicks()));
        List<Float> damage = new ArrayList<>();
        for (long now = 175; now < 225; now++) {
            assertTrue(stop.activeAt(now));
            assertTrue(session.advance(now, stop.activeAt(now)));
            assertFalse(session.resolve(now, stop.activeAt(now), () -> true, target -> true, target -> damage.add(115.5F)));
        }
        assertTrue(damage.isEmpty());
        assertTrue(stop.activeAt(225));
        assertTrue(session.resolve(225, stop.activeAt(225), () -> stop.activeAt(225), target -> true, target -> {
            damage.add(session.branch().damage(new dev.combatprototype.attack.PveDamage.Snapshot(1,15,6)));
            stop.effectiveAttack(225);
        }));
        stop.stop(); // The live manager invokes this through endDimensionCut in the same tick.
        assertEquals(List.of(115.5F), damage);
        assertFalse(stop.activeAt(225));
        assertFalse(stop.activeAt(235));
    }

    private static final class Target {
        boolean alive = true;
        boolean loaded = true;
        boolean sameDimension = true;
        boolean legal = true;
        boolean valid() { return alive && loaded && sameDimension && legal; }
    }

    @Test void ut09RevalidateSnapshotSkipsDeadUnloadedMovedAndIllegalTargets() {
        var dead = new Target();
        var unloaded = new Target();
        var moved = new Target();
        var illegal = new Target();
        var survivor = new Target();
        var original = new ArrayList<>(List.of(dead, unloaded, moved, illegal, survivor));
        var session = new DimensionCutSession<Target>(0, 16, 50);
        session.release(40, true, original, Set.of());
        dead.alive = false;
        unloaded.loaded = false;
        moved.sameDimension = false;
        illegal.legal = false;
        original.add(new Target());
        List<Target> hit = new ArrayList<>();
        assertTrue(session.resolve(90, true, () -> true, Target::valid, hit::add));
        assertEquals(List.of(survivor), hit);
        assertTrue(session.targets().isEmpty());
    }

    @ParameterizedTest @ValueSource(strings = {"disconnect", "death", "leave_sphere", "dimension_change", "server_stop", "source_replaced"})
    void ut10InvalidLifecycleAtPerformanceTick20ReleasesStateWithoutLateDamage(String reason) {
        var stop = new TimeStopLifetime(0, 180, 10);
        var session = session(0);
        session.release(40, true, List.of("target"), Set.of(UUID.randomUUID()));
        assertTrue(stop.beginPerformance(40, UUID.randomUUID(), 50));
        assertTrue(session.advance(59, true));
        assertFalse(session.advance(60, false), reason);
        stop.stop();
        assertEquals(DimensionCutSession.Stage.CANCELLED, session.stage(), reason);
        assertTrue(session.audience().isEmpty(), reason);
        assertTrue(session.targets().isEmpty(), reason);
        assertFalse(stop.activeAt(60), reason);
        assertFalse(session.resolve(90, true, () -> true, target -> true, target -> fail(reason)));
    }

    @Test void audienceAndTargetsAreImmutableStartSnapshots() {
        var audience = new HashSet<>(Set.of(UUID.randomUUID()));
        Set<UUID> expected = Set.copyOf(audience);
        var targets = new ArrayList<>(List.of("original"));
        var session = session(0);
        session.release(40, true, targets, audience);
        audience.add(UUID.randomUUID());
        targets.add("late");
        assertEquals(expected, session.audience());
        assertEquals(List.of("original"), session.targets());
        assertThrows(UnsupportedOperationException.class, () -> session.audience().clear());
        assertThrows(UnsupportedOperationException.class, () -> session.targets().clear());
    }

    @Test void cancellationOrReentrantResolveDuringDamageCannotHitAgain() {
        var session = session(0);
        session.release(40, true, List.of("first", "second"), Set.of(UUID.randomUUID()));
        List<String> hit = new ArrayList<>();
        assertFalse(session.resolve(90, true, () -> true, target -> true, target -> {
            hit.add(target);
            assertFalse(session.resolve(90, true, () -> true, ignored -> true, ignored -> fail("Reentrant resolve")));
            session.cancel();
        }));
        assertEquals(List.of("first"), hit);
        assertEquals(DimensionCutSession.Stage.CANCELLED, session.stage());
        assertTrue(session.audience().isEmpty());
    }

    @Test void permissionCallbacksMustLeaveTheActorValidBeforeDamage() {
        var session = session(0);
        session.release(40, true, List.of("target"), Set.of());
        var actorValid = new AtomicBoolean(true);
        assertFalse(session.resolve(90, true, actorValid::get, target -> {
            actorValid.set(false);
            return true;
        }, target -> fail("Actor invalidated by target callback")));
        assertEquals(DimensionCutSession.Stage.CANCELLED, session.stage());
    }

    @Test void aThrowingDamageCallbackConsumesTheSessionAndCleansSnapshots() {
        var session = session(0);
        session.release(40, true, List.of("target"), Set.of(UUID.randomUUID()));
        assertThrows(IllegalStateException.class, () -> session.resolve(90, true, () -> true, target -> true,
                target -> { throw new IllegalStateException("Damage callback"); }));
        assertEquals(DimensionCutSession.Stage.CANCELLED, session.stage());
        assertTrue(session.targets().isEmpty());
        assertTrue(session.audience().isEmpty());
        assertFalse(session.resolve(90, true, () -> true, target -> true, target -> fail("Retry after exception")));
    }

    @Test void missedEndpointAndReversedClockCancelInsteadOfApplyingLateDamage() {
        var late = session(0);
        late.release(40, true, List.of("target"), Set.of());
        assertFalse(late.resolve(91, true, () -> true, target -> true, target -> fail("Late damage")));
        assertEquals(DimensionCutSession.Stage.CANCELLED, late.stage());
        var reversed = session(0);
        reversed.advance(100, true);
        assertEquals(DimensionCutSession.Branch.NONE, reversed.release(99, true, List.of(), Set.of()));
    }

    private static DimensionCutSession<String> session(long started) {
        return new DimensionCutSession<>(started, 16, 50);
    }
}
