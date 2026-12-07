package dev.combatprototype.rating;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.entity.player.Player;
import org.junit.jupiter.api.Test;

import static dev.combatprototype.rating.RatingLedger.Outcome.*;
import static dev.combatprototype.rating.RatingProgression.Settlement.*;
import static dev.combatprototype.rating.RatingRank.*;
import static dev.combatprototype.rating.RatingRank.Permission.*;
import static dev.combatprototype.rating.RatingRules.UNITS_PER_POINT;
import static org.junit.jupiter.api.Assertions.*;

class RatingProgressionTest {
    @Test void sc01EndpointsAndExclusivePermissions() {
        int[] points = {0, 99, 100, 249, 250, 499, 500, 749, 750, 999, 1000, 1199, 1200, 1499, 1500};
        RatingRank[] ranks = {NONE, NONE, D, D, C, C, B, B, A, A, S, S, SS, SS, SSS};
        var basic = EnumSet.of(BASIC_PARRY);
        var step = EnumSet.of(STEP, ENHANCED_COUNTER);
        var phase = EnumSet.of(PERFECT_PHASE, SMALL_DERIVATION);
        var stop = EnumSet.of(TIME_STOP, LARGE_DERIVATION);
        var ultimate = EnumSet.of(TIME_STOP, LARGE_DERIVATION, DIMENSION_CUT, BODYSLAM);
        var permissions = List.of(basic, basic, basic, basic, basic, basic, step, step, phase, phase,
                stop, stop, stop, stop, ultimate);
        for (int i = 0; i < points.length; i++) {
            assertEquals(ranks[i], RatingRank.fromScore(points[i]), "lookup for " + points[i]);
            var rank = established(points[i]).snapshot(10).effectiveRank();
            assertEquals(ranks[i], rank, "effective rank for " + points[i]);
            for (var permission : RatingRank.Permission.values()) {
                assertEquals(permissions.get(i).contains(permission), rank.permits(permission),
                        "permission " + permission + " at " + points[i]);
            }
        }

        var fractional = new RatingProgression(0);
        fractional.record(0, units(1_500) - 1);
        fractional.maintain(10, false);
        assertEquals(SS, fractional.snapshot(10).effectiveRank());
        fractional.record(11, 1);
        assertEquals(SSS, fractional.snapshot(11).projectedRank());
    }

    @Test void sc03UpAndDownKeepOldPermissionForTenTicksAndResolveOnce() {
        var up = established(749);
        add(up, 11, 1);
        assertEquals(21, up.snapshot(11).transitionEndsAt());
        add(up, 12, 300);
        add(up, 13, -30);
        up.maintain(20, false);
        var pending = up.snapshot(20);
        assertEquals(B, pending.effectiveRank());
        assertTrue(pending.effectiveRank().permits(STEP));
        assertEquals(S, pending.projectedRank());
        assertEquals(units(720), pending.availableUnits());
        assertEquals(2, pending.queuedEvents());
        assertTrue(up.pausesDecay());
        up.maintain(21, false);
        var settled = up.snapshot(21);
        assertEquals(S, settled.effectiveRank());
        assertEquals(units(1020), settled.availableUnits());
        assertEquals(0, settled.queuedEvents());
        assertEquals(-1, settled.transitionEndsAt());
        assertFalse(up.pausesDecay());

        var down = established(750);
        add(down, 11, -1);
        add(down, 12, 1);
        var recovering = down.snapshot(20);
        assertEquals(A, recovering.effectiveRank());
        assertTrue(recovering.effectiveRank().permits(SMALL_DERIVATION));
        assertEquals(units(749), recovering.availableUnits());
        assertEquals(units(750), recovering.projectedUnits());
        down.maintain(21, false);
        assertEquals(A, down.snapshot(21).effectiveRank());
        assertEquals(-1, down.snapshot(21).transitionEndsAt());
    }

    @Test void sc03NaturalDecayStaysPausedThroughTheWindowCloseTick() {
        var state = established(749);
        var ledger = new RatingLedger(state);
        add(state, 101, 1);
        assertEquals(PAUSED, ledger.endTick(101, false).outcome());
        var pausedBeforeClose = state.pausesDecay();
        state.maintain(111, false);
        assertEquals(PAUSED, ledger.endTick(111, pausedBeforeClose).outcome());
        assertEquals(750, ledger.score());
        assertEquals(DECAY, ledger.endTick(112, false).outcome());
        assertEquals(749.45, ledger.score());
        assertEquals(A, state.snapshot(112).effectiveRank());
    }

    @Test void basicParryFollowsEffectivePermissionInBothDirections() {
        var up = established(499);
        var upLedger = new RatingLedger(up);
        assertEquals(649, upLedger.defense(11, 1, true, false).balance());
        assertEquals(C, up.snapshot(11).effectiveRank());
        assertEquals(650, upLedger.defense(12, 2, true, true).balance());
        up.maintain(21, false);
        assertEquals(INELIGIBLE, upLedger.defense(21, 3, true, false).outcome());

        var down = established(500);
        var downLedger = new RatingLedger(down);
        assertEquals(470, downLedger.damage(11, 1, true, 1, 20).balance());
        assertEquals(B, down.snapshot(11).effectiveRank());
        assertEquals(INELIGIBLE, downLedger.defense(12, 2, true, true).outcome());
        down.maintain(21, false);
        assertEquals(C, down.snapshot(21).effectiveRank());
        assertEquals(620, downLedger.defense(21, 3, true, false).balance());
    }

    @Test void orderedQueueCapsTheGainBeforeDamageAndRequiresAvailableBalanceToCommit() {
        var state = established(700);
        add(state, 11, 790);
        add(state, 12, 50);
        add(state, 12, -60);
        var pending = state.snapshot(12);
        assertEquals(units(1490), pending.settledUnits());
        assertEquals(units(1430), pending.availableUnits());
        assertEquals(units(1440), pending.projectedUnits());
        assertNull(state.tryCommit(12, 1, STEP, 1440, true));
        assertEquals(pending, state.snapshot(12));
        var commitment = state.tryCommit(12, 2, STEP, 1400, true);
        assertNotNull(commitment);
        assertEquals(units(1430), commitment.eligibilityUnits());
        assertEquals(units(1440), commitment.qualification().settledUnits());
        assertEquals(21, commitment.qualification().transitionEndsAt());
        assertEquals(0, commitment.qualification().queuedEvents());
        assertTrue(state.settle(12, commitment, NO_CONSUMPTION));
        state.maintain(21, false);
        assertEquals(units(1440), state.snapshot(21).projectedUnits());
    }

    @Test void delayedAttackFinishIsOrderedAtItsReceiptAndReplayedSourcesDoNotReachTheQueue() {
        var state = established(749);
        var ledger = new RatingLedger(state);
        var target = new UUID(0, 1);
        long oldAttackId = 1;
        ledger.beginAttack(oldAttackId, RatingRules.Move.FORWARD_FIST, 35, false, false);
        ledger.contact(11, oldAttackId, target, 0, true, false);
        assertEquals(ACCEPTED, ledger.redeemDodge(11, 2, 1, false, false).outcome());
        assertEquals(ACCEPTED, ledger.damage(12, 4, true, 1, 20).outcome());
        assertEquals(DUPLICATE_OR_STALE, ledger.damage(12, 3, true, 20, 20).outcome());
        assertEquals(ACCEPTED, ledger.finishAttack(12, oldAttackId).outcome());
        assertEquals(NO_OPEN_ATTACK, ledger.finishAttack(12, oldAttackId).outcome());
        var snapshot = state.snapshot(12);
        assertEquals(2, snapshot.queuedEvents());
        assertEquals(4, snapshot.resourceSequence()); // One initial event and three combat receipts.
        assertEquals(720.5, (double) snapshot.availableUnits() / UNITS_PER_POINT);
        assertEquals(755.5, ledger.score());
        state.maintain(21, false);
        assertEquals(A, state.snapshot(21).effectiveRank());
    }

    @Test void committingOnTheClosingTickUsesTheOldPermissionUntilMaintenance() {
        var state = established(750);
        add(state, 11, -1);
        var commitment = state.tryCommit(21, 1, SMALL_DERIVATION, 500, true);
        assertNotNull(commitment);
        assertEquals(A, commitment.qualification().effectiveRank());
        state.maintain(21, false);
        assertEquals(B, state.snapshot(21).effectiveRank());
        assertTrue(state.settle(21, commitment, CONSUMED));
        assertEquals(units(249), state.projectedUnits());
        assertNull(state.tryCommit(21, 2, SMALL_DERIVATION, 1, true));
        assertFalse(state.settle(21, commitment, CONSUMED));
    }

    @Test void ii48FollowupUsesNewBalanceAndCooldownInTheOriginalWindow() {
        var state = established(1500);
        var first = state.tryCommit(20, 1, TIME_STOP, 900, true);
        assertNotNull(first);
        assertNull(state.tryCommit(21, 2, LARGE_DERIVATION, 500, true));
        assertTrue(state.settle(21, first, CONSUMED));
        add(state, 22, 25);
        add(state, 22, -20);
        assertNull(state.tryCommit(22, 2, LARGE_DERIVATION, 600, true));
        assertNull(state.tryCommit(22, 2, LARGE_DERIVATION, 500, false));
        var second = state.tryCommit(22, 2, LARGE_DERIVATION, 500, true);
        assertNotNull(second);
        assertEquals(SSS, second.qualification().effectiveRank());
        assertEquals(units(580), second.eligibilityUnits());
        assertEquals(units(605), second.qualification().settledUnits());
        assertEquals(31, second.qualification().transitionEndsAt());
        assertFalse(state.settle(22, first, CONSUMED));
        assertTrue(state.settle(23, second, CONSUMED));
        state.maintain(31, false);
        assertEquals(D, state.snapshot(31).effectiveRank());
        assertEquals(units(105), state.projectedUnits());
        assertEquals(0, state.topLockUntil());
    }

    @Test void sc15TopRankLasts600TicksAndTheNext1200TicksCapAt1499() {
        var state = established(1500);
        assertEquals(610, state.snapshot(10).sssDeadline());
        assertFalse(state.maintain(609, false));
        assertTrue(state.pausesDecay());
        assertTrue(state.maintain(610, false));
        assertEquals(NONE, state.snapshot(610).effectiveRank());
        assertEquals(0, state.projectedUnits());
        assertEquals(1810, state.topLockUntil());

        add(state, 611, 800);
        state.maintain(621, false);
        assertTrue(state.snapshot(621).effectiveRank().permits(SMALL_DERIVATION));
        add(state, 622, 250);
        state.maintain(632, false);
        assertTrue(state.snapshot(632).effectiveRank().permits(TIME_STOP));
        add(state, 633, 500);
        state.maintain(643, false);
        assertEquals(SS, state.snapshot(643).effectiveRank());
        assertTrue(state.snapshot(643).effectiveRank().permits(LARGE_DERIVATION));

        add(state, 1809, 50);
        assertEquals(units(1499), state.projectedUnits());
        state.maintain(1810, false);
        assertEquals(units(1499), state.projectedUnits());
        add(state, 1810, 1);
        assertEquals(units(1500), state.projectedUnits());
        state.maintain(1820, false);
        assertEquals(SSS, state.snapshot(1820).effectiveRank());
        assertEquals(2420, state.snapshot(1820).sssDeadline());
    }

    @Test void sc16DeadlineTickCommitmentCanFinishWithoutTimeoutPenalty() {
        var state = established(1500);
        var action = state.tryCommit(610, 1, DIMENSION_CUT, 900, true);
        assertNotNull(action);
        assertFalse(state.maintain(610, true));
        assertTrue(state.snapshot(610).expiryPending());
        assertTrue(state.committed());
        state.maintain(615, false);
        assertTrue(state.settle(615, action, CONSUMED));
        assertEquals(units(600), state.projectedUnits());
        assertEquals(SSS, state.snapshot(615).effectiveRank());
        state.maintain(625, false);
        assertEquals(B, state.snapshot(625).effectiveRank());
        assertEquals(-1, state.snapshot(625).sssDeadline());
        assertFalse(state.snapshot(625).expiryPending());
        assertEquals(0, state.topLockUntil());
    }

    @Test void recognizedBossPauseMovesTheDeadlineAndAnUnconsumedCommitmentCannotRefreshIt() {
        var state = established(1500);
        state.maintain(608, false);
        state.maintain(609, true);
        state.maintain(610, true);
        assertEquals(612, state.snapshot(610).sssDeadline());
        var action = state.tryCommit(611, 1, BODYSLAM, 500, true);
        assertNotNull(action);
        state.maintain(611, true);
        state.maintain(612, true);
        assertTrue(state.snapshot(612).expiryPending());
        add(state, 613, -100);
        state.maintain(623, false);
        assertEquals(SS, state.snapshot(623).effectiveRank());
        assertTrue(state.snapshot(623).expiryPending());
        assertTrue(state.settle(624, action, NO_CONSUMPTION));
        assertEquals(0, state.projectedUnits());
        assertEquals(1824, state.topLockUntil());
    }

    @Test void settlementOnTheDeadlineTickDoesNotPauseTheTimeOccupiedByTheCommitment() {
        var state = established(1500);
        var action = state.tryCommit(609, 1, BODYSLAM, 500, true);
        assertNotNull(action);
        state.maintain(609, true);
        assertTrue(state.settle(610, action, NO_CONSUMPTION));
        assertTrue(state.maintain(610, true));
        assertEquals(1810, state.topLockUntil());
    }

    @Test void restartRetainsTheVersionedTopLockAndCooldownButResetsOrdinaryState() throws IOException {
        var expired = established(1500);
        expired.maintain(610, false);
        var entityData = new CompoundTag();
        var persisted = new CompoundTag();
        entityData.put(Player.PERSISTED_NBT_TAG, persisted);
        persisted.putLong("combatprototype:dimension_cut_ready_at", 5000);
        RatingTopLock.save(entityData, expired.topLockUntil());
        add(expired, 650, 800);
        var bytes = new ByteArrayOutputStream();
        NbtIo.write(entityData, new DataOutputStream(bytes));
        var loaded = NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        var reconnected = new RatingProgression(RatingTopLock.load(loaded));
        assertEquals(1810, reconnected.topLockUntil());
        assertEquals(5000, loaded.getCompound(Player.PERSISTED_NBT_TAG).getLong("combatprototype:dimension_cut_ready_at"));
        assertEquals(0, reconnected.projectedUnits());
        assertEquals(-1, reconnected.snapshot(650).transitionEndsAt());
        add(reconnected, 650, 1500);
        assertEquals(units(1499), reconnected.projectedUnits());
        reconnected.clear();
        assertEquals(1810, reconnected.topLockUntil());
        assertEquals(NONE, reconnected.snapshot(650).effectiveRank());
        loaded.getCompound(Player.PERSISTED_NBT_TAG).putString(RatingTopLock.KEY, "invalid");
        assertEquals(0, RatingTopLock.load(loaded));
    }

    @Test void emergencyOverlayIsImmediateAndGenerationBoundWithoutChangingTheLock() {
        var state = new RatingProgression(1200);
        add(state, 7, 800);
        assertTrue(state.enterEmergency(10));
        var emergency = state.snapshot(7);
        assertEquals(SSS, emergency.effectiveRank());
        assertEquals(-1, emergency.transitionEndsAt());
        assertEquals(-1, emergency.sssDeadline());
        assertEquals(1200, emergency.topLockUntil());
        assertFalse(state.exitEmergency(9));
        assertTrue(state.exitEmergency(10));
        assertEquals(NONE, state.snapshot(8).effectiveRank());
        assertEquals(0, state.projectedUnits());
        assertFalse(state.enterEmergency(10));
        assertTrue(state.enterEmergency(11));
        assertFalse(state.exitEmergency(10));
        assertEquals(11, state.snapshot(8).emergencyGeneration());
    }

    private static RatingProgression established(int points) {
        var progression = new RatingProgression(0);
        add(progression, 0, points);
        progression.maintain(10, false);
        return progression;
    }

    private static void add(RatingProgression state, long tick, int points) {
        state.record(tick, units(points));
    }

    private static int units(int points) {
        return points * UNITS_PER_POINT;
    }
}
