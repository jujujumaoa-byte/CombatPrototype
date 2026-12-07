package dev.combatprototype.ability;

import dev.combatprototype.rating.RatingProgression.AbilityLock;
import dev.combatprototype.rating.RatingRank;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** A locked rating snapshot and up to two independently owned executions. */
public final class AbilityTransaction {
    public enum Phase { EXECUTING, WAITING_FOR_DERIVED, WAITING_FOR_PRIMARY, FINISHED, SETTLED }
    enum Completion { ACTIVE, NORMAL, TECHNICAL_FAILURE }

    public static final class Execution {
        private final AbilityTransaction transaction;
        private final long executionId;
        private final Ability ability;
        private Completion completion = Completion.ACTIVE;
        private boolean benefited;
        private Runnable cleanup;
        private Set<UUID> directDamageTargets;

        private Execution(AbilityTransaction transaction, long executionId, Ability ability) {
            this.transaction = transaction;
            this.executionId = executionId;
            this.ability = ability;
        }

        public long executionId() { return executionId; }
        public long transactionId() { return transaction.id(); }
        public Ability ability() { return ability; }
        public AbilityTransaction transaction() { return transaction; }
        public boolean benefited() { return benefited; }

        boolean open() { return completion == Completion.ACTIVE; }
        boolean claimDirectDamage(UUID target) {
            if (directDamageTargets == null) directDamageTargets = new HashSet<>();
            return directDamageTargets.add(target);
        }
        private int cost() { return completion == Completion.TECHNICAL_FAILURE && !benefited ? 0 : ability.cost(); }
    }

    private final UUID player;
    private final ResourceKey<Level> dimension;
    private final AbilityLock lock;
    private final Execution primary;
    private Execution derived;
    private boolean settled;

    AbilityTransaction(UUID player, ResourceKey<Level> dimension, AbilityLock lock, Ability ability) {
        this.player = player;
        this.dimension = dimension;
        this.lock = lock;
        primary = new Execution(this, lock.transactionId(), ability);
    }

    public UUID player() { return player; }
    public ResourceKey<Level> dimension() { return dimension; }
    public long id() { return lock.transactionId(); }
    public long startingTick() { return lock.qualification().tick(); }
    public double lockedScore() { return lock.lockedScore(); }
    public RatingRank lockedEffectiveRank() { return lock.qualification().effectiveRank(); }
    public double validHurtPenalty() { return lock.validHurtPenalty(); }
    public Execution primary() { return primary; }
    public Execution derived() { return derived; }
    public int highestCost() { return Math.max(primary.cost(), derived == null ? 0 : derived.cost()); }

    public Phase phase() {
        if (settled) return Phase.SETTLED;
        if (!primary.open()) return derived != null && derived.open() ? Phase.WAITING_FOR_DERIVED : Phase.FINISHED;
        return derived != null && !derived.open() ? Phase.WAITING_FOR_PRIMARY : Phase.EXECUTING;
    }

    AbilityLock lock() { return lock; }

    boolean canDerive(Ability ability, Execution source) {
        return source == primary && source.open() && derived == null && ability.derivesFrom(primary.ability())
                && lockedEffectiveRank().permits(ability.permission()) && lock.canAfford(ability.cost());
    }

    long emergencyGeneration() { return lock.qualification().emergencyGeneration(); }

    boolean retryEmergencyDerived(Execution execution) {
        if (emergencyGeneration() == 0 || !primary.open() || execution != derived
                || execution.completion != Completion.TECHNICAL_FAILURE || execution.benefited()) return false;
        derived = null;
        return true;
    }

    Execution derive(long executionId, Ability ability, Execution source) {
        if (executionId <= id() || !canDerive(ability, source)) return null;
        derived = new Execution(this, executionId, ability);
        return derived;
    }

    boolean benefit(Execution execution) {
        if (!ownsOpen(execution) || execution.benefited) return false;
        execution.benefited = true;
        return true;
    }

    void onAbort(Execution execution, Runnable cleanup) {
        if (ownsOpen(execution) && execution.cleanup == null) execution.cleanup = cleanup;
    }

    boolean close(Execution execution, Completion completion) {
        if (!ownsOpen(execution)) return false;
        execution.completion = completion;
        return true;
    }

    Runnable takeCleanup(Execution execution) {
        var cleanup = execution.cleanup;
        execution.cleanup = null;
        return cleanup;
    }

    boolean settle() {
        if (phase() != Phase.FINISHED) return false;
        settled = true;
        return true;
    }

    private boolean ownsOpen(Execution execution) {
        return execution != null && execution.open() && (execution == primary || execution == derived);
    }
}
