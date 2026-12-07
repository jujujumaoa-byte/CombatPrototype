package dev.combatprototype.rating;

import java.util.ArrayDeque;

import static dev.combatprototype.rating.RatingRules.MAX_SCORE;
import static dev.combatprototype.rating.RatingRules.UNITS_PER_POINT;

/** Server-thread state for the rating balance, effective permissions and ordinary SSS clock. */
public final class RatingProgression {
    /** Balances use fixed-point score units. Projected balance includes all queued events in order. */
    public record Snapshot(long tick, RatingRank effectiveRank, RatingRank projectedRank, int settledUnits,
                           int availableUnits, int projectedUnits, int queuedEvents, long resourceSequence,
                           long transitionEndsAt, long sssDeadline, boolean expiryPending, long topLockUntil,
                           long emergencyGeneration) {
        public boolean canAfford(int points) { return points >= 0 && points <= availableUnits / UNITS_PER_POINT; }
    }

    /** Qualification describes the merged state and eligibilityUnits records the pre-merge spending limit. */
    public record Commitment(long transactionId, int costPoints, RatingRank.Permission permission,
                             Snapshot qualification, int eligibilityUnits) {}

    /** The ability owns this snapshot and collects damage without moving its displayed balance. */
    public static final class AbilityLock {
        private final Commitment commitment;
        private int hurtUnits;

        private AbilityLock(Commitment commitment) { this.commitment = commitment; }

        public long transactionId() { return commitment.transactionId(); }
        public Snapshot qualification() { return commitment.qualification(); }
        public double lockedScore() { return (double) qualification().settledUnits() / UNITS_PER_POINT; }
        public double validHurtPenalty() { return (double) hurtUnits / UNITS_PER_POINT; }
        public boolean canAfford(int points) {
            return points >= 0 && points <= Math.min(commitment.eligibilityUnits(), qualification().settledUnits()) / UNITS_PER_POINT;
        }
    }

    public enum Settlement { CONSUMED, NO_CONSUMPTION }

    private record ResourceEvent(long sequence, int appliedDelta) {}

    private static final int MAX_UNITS = MAX_SCORE * UNITS_PER_POINT;
    private static final int TOP_LOCK_UNITS = (MAX_SCORE - 1) * UNITS_PER_POINT;
    private static final int TRANSITION_TICKS = 10;
    private static final int SSS_TICKS = 600;
    private static final int TOP_LOCK_TICKS = 1200;
    private static final long INACTIVE = -1;

    private final ArrayDeque<ResourceEvent> pending = new ArrayDeque<>();
    private int settledUnits, availableUnits, projectedUnits;
    private RatingRank effectiveRank = RatingRank.NONE;
    private long topLockUntil;
    private long resourceSequence, lastCommitId, emergencyGeneration, lastEmergencyGeneration;
    private long lastMaintainedTick = INACTIVE, lastEventTick = INACTIVE;
    private long lastSettlementTick = INACTIVE;
    private long lastAbilitySettlementTick = INACTIVE;
    private long transitionEndsAt = INACTIVE, sssDeadline = INACTIVE;
    private boolean expiryPending, paidDowngrade;
    private Commitment commitment;
    private AbilityLock abilityLock;

    RatingProgression(long topLockUntil) {
        this.topLockUntil = Math.max(0, topLockUntil);
    }

    Snapshot snapshot(long tick) {
        if (emergency()) {
            return new Snapshot(tick, RatingRank.SSS, RatingRank.SSS, MAX_UNITS, MAX_UNITS, MAX_UNITS, 0,
                    resourceSequence, INACTIVE, INACTIVE, false, topLockUntil, emergencyGeneration);
        }
        return new Snapshot(tick, effectiveRank, projectedRank(), settledUnits, availableUnits, projectedUnits,
                pending.size(), resourceSequence, transitionEndsAt, sssDeadline, expiryPending, topLockUntil, 0);
    }

    int projectedUnits() { return projectedUnits; }
    long topLockUntil() { return topLockUntil; }
    boolean transitioning() { return transitionEndsAt != INACTIVE; }
    boolean emergency() { return emergencyGeneration != 0; }
    boolean committed() { return commitment != null; }
    boolean abilityLocked() { return abilityLock != null; }
    int ordinaryCommittedCost() { return commitment == null ? 0 : commitment.costPoints(); }
    boolean ownsAbilityLock(AbilityLock lock) { return lock != null && abilityLock == lock; }
    double pendingAbilityHurt() { return abilityLock == null ? 0 : abilityLock.validHurtPenalty(); }
    int projectedUnitsAfterAbilityHurt() {
        return abilityLock == null ? projectedUnits : Math.max(0, projectedUnits - abilityLock.hurtUnits);
    }
    boolean abilitySettledOn(long tick) { return lastAbilitySettlementTick == tick; }
    boolean pausesDecay() { return transitioning() || emergency() || abilityLocked() || effectiveRank == RatingRank.SSS; }
    boolean acceptsTick(long tick) { return tick >= lastMaintainedTick && tick >= lastEventTick; }
    boolean permits(RatingRank.Permission permission) { return !emergency() && effectiveRank.permits(permission); }

    void record(long tick, int deltaUnits) {
        if (deltaUnits == 0 || emergency() || abilityLocked() || !acceptsTick(tick)) return;
        lastEventTick = tick;
        long sequence = ++resourceSequence;
        int cap = tick < topLockUntil ? TOP_LOCK_UNITS : MAX_UNITS;
        int next = Math.clamp((long) projectedUnits + deltaUnits, 0, cap);
        if (transitioning()) {
            // Store the realized delta so replay preserves saturation and the cap in force at this event.
            pending.addLast(new ResourceEvent(sequence, next - projectedUnits));
            if (deltaUnits < 0) availableUnits = Math.max(0, availableUnits + deltaUnits);
            projectedUnits = next;
        } else {
            settledUnits = availableUnits = projectedUnits = next;
            if (projectedRank() != effectiveRank) transitionEndsAt = tick + TRANSITION_TICKS;
        }
    }

    Commitment tryCommit(long tick, long transactionId, RatingRank.Permission permission, int costPoints,
                         boolean cooldownReady) {
        if (!acceptsTick(tick) || committed() || permission == null || !permits(permission) || !cooldownReady
                || transactionId <= lastCommitId || costPoints < 0 || costPoints > MAX_SCORE) return null;
        int eligibilityUnits = availableUnits;
        if (eligibilityUnits < costPoints * UNITS_PER_POINT) return null;

        lastEventTick = tick;
        lastCommitId = transactionId;
        mergePending();
        commitment = new Commitment(transactionId, costPoints, permission, snapshot(tick), eligibilityUnits);
        return commitment;
    }

    boolean settle(long tick, Commitment expected, Settlement settlement) {
        if (abilityLocked() || !acceptsTick(tick) || expected == null || expected != commitment || settlement == null) return false;
        return settleCost(tick, settlement == Settlement.CONSUMED ? expected.costPoints() : 0, 0);
    }

    AbilityLock tryLockAbility(long tick, long transactionId, RatingRank.Permission permission, int costPoints,
                               boolean cooldownReady) {
        var accepted = tryCommit(tick, transactionId, permission, costPoints, cooldownReady);
        if (accepted == null) return null;
        abilityLock = new AbilityLock(accepted);
        return abilityLock;
    }

    AbilityLock lockEmergencyAbility(long tick, long transactionId, long generation) {
        if (generation <= 0 || emergencyGeneration != generation || abilityLocked() || transactionId <= lastCommitId) return null;
        lastCommitId = transactionId;
        abilityLock = new AbilityLock(new Commitment(transactionId, 0, RatingRank.Permission.TIME_STOP, snapshot(tick), MAX_UNITS));
        return abilityLock;
    }

    boolean recordAbilityHurt(long tick, int deltaUnits) {
        if (emergency() || !abilityLocked() || !acceptsTick(tick) || deltaUnits >= 0) return false;
        lastEventTick = tick;
        ++resourceSequence;
        abilityLock.hurtUnits = (int) Math.min(Integer.MAX_VALUE, (long) abilityLock.hurtUnits - deltaUnits);
        return true;
    }

    boolean settleAbility(long tick, AbilityLock expected, int costPoints, boolean death) {
        if (!acceptsTick(tick) || expected == null || expected != abilityLock || !expected.canAfford(costPoints)) return false;
        abilityLock = null;
        if (emergency()) return true;
        lastAbilitySettlementTick = tick;
        if (death) {
            commitment = null;
            return true;
        }
        return settleCost(tick, costPoints, expected.hurtUnits);
    }

    private boolean settleCost(long tick, int costPoints, int hurtUnits) {
        lastEventTick = tick;
        lastSettlementTick = tick;
        int loss = (int) Math.min(MAX_UNITS, (long) costPoints * UNITS_PER_POINT + hurtUnits);
        record(tick, -loss);
        if (costPoints > 0 && (effectiveRank == RatingRank.SSS || expiryPending) && projectedUnits < MAX_UNITS) paidDowngrade = true;
        commitment = null;
        resolveExpiry(tick);
        return true;
    }

    /** World maintenance follows this tick's combat events. Returns whether a top lock was applied. */
    boolean maintain(long tick, boolean bossPaused) {
        if (tick <= lastMaintainedTick || !acceptsTick(tick)) return false;
        if (sssDeadline != INACTIVE && !expiryPending && bossPaused && !committed()) {
            // A commitment that settled before maintenance still occupied its final tick.
            sssDeadline += tick - Math.max(lastMaintainedTick, lastSettlementTick);
        }
        lastMaintainedTick = tick;

        // Preserve an expiry encountered during a commitment even if this maintenance drops the effective rank.
        if (committed()) latchExpiry(tick);
        if (transitioning() && tick >= transitionEndsAt) finishTransition(tick);
        latchExpiry(tick);
        return resolveExpiry(tick);
    }

    boolean acceptsEmergency(long generation) { return generation > lastEmergencyGeneration && !emergency(); }

    boolean enterEmergency(long generation) {
        if (!acceptsEmergency(generation) || committed() || abilityLocked()) return false;
        clear();
        emergencyGeneration = lastEmergencyGeneration = generation;
        return true;
    }

    boolean exitEmergency(long generation) {
        if (!emergency() || generation != emergencyGeneration) return false;
        clear();
        return true;
    }

    void clear() {
        pending.clear();
        settledUnits = availableUnits = projectedUnits = 0;
        effectiveRank = RatingRank.NONE;
        transitionEndsAt = sssDeadline = INACTIVE;
        expiryPending = paidDowngrade = false;
        commitment = null;
        abilityLock = null;
        emergencyGeneration = 0;
    }

    private RatingRank projectedRank() {
        return RatingRank.fromScore(projectedUnits / UNITS_PER_POINT);
    }

    private void mergePending() {
        for (var event : pending) settledUnits += event.appliedDelta();
        availableUnits = settledUnits;
        pending.clear();
    }

    private void finishTransition(long tick) {
        mergePending();
        transitionEndsAt = INACTIVE;
        RatingRank next = projectedRank();
        if (next == effectiveRank) return;

        effectiveRank = next;
        if (next == RatingRank.SSS) {
            if (!expiryPending) sssDeadline = tick + SSS_TICKS;
        } else {
            sssDeadline = INACTIVE;
            if (!expiryPending) paidDowngrade = false;
        }
    }

    private void latchExpiry(long tick) {
        if (sssDeadline != INACTIVE && tick >= sssDeadline) expiryPending = true;
    }

    private boolean resolveExpiry(long tick) {
        if (!expiryPending || committed()) return false;
        if (paidDowngrade) {
            if (effectiveRank != RatingRank.SSS) {
                expiryPending = paidDowngrade = false;
                return false;
            }
            if (projectedUnits < MAX_UNITS) return false;
        }
        clear();
        topLockUntil = tick + TOP_LOCK_TICKS;
        return true;
    }
}
