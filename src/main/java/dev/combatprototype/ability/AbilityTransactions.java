package dev.combatprototype.ability;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.ability.AbilityTransaction.Completion;
import dev.combatprototype.ability.AbilityTransaction.Execution;
import dev.combatprototype.ability.AbilityTransaction.Phase;
import dev.combatprototype.attack.CombatDiagnostics;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.mixin.LivingEntityDamageAccess;
import dev.combatprototype.rating.ServerRating;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/** Server-thread coordinator for commit, execution receipts, cleanup and exactly-once settlement. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class AbilityTransactions {
    public enum Termination { DIMENSION_CHANGE, DEATH, LOGOUT, PLAYER_REPLACED, SERVER_STOP, EMERGENCY_HANDOFF }

    private static final class Owner {
        final ServerPlayer player;
        long lastRequest;
        AbilityTransaction transaction;
        Termination termination;
        int cleanupDepth;

        Owner(ServerPlayer player) { this.player = player; }
    }

    private static final Map<UUID, Owner> OWNERS = new HashMap<>();

    public static boolean emergencySlotReady(ServerPlayer player) {
        if (!player.server.isSameThread()) return false;
        var owner = OWNERS.get(player.getUUID());
        return owner == null || owner.player == player && owner.transaction == null && owner.cleanupDepth == 0;
    }

    public static Execution openEmergency(ServerPlayer player, long generation) {
        if (!emergencySlotReady(player)) return null;
        var owner = OWNERS.computeIfAbsent(player.getUUID(), ignored -> new Owner(player));
        long id = AbilityRequest.direct(player, Ability.TIME_STOP, true).requestId();
        var lock = ServerRating.lockEmergencyAbility(player, id, generation);
        if (lock == null) return null;
        owner.lastRequest = Math.max(owner.lastRequest, id);
        owner.transaction = new AbilityTransaction(player.getUUID(), player.level().dimension(), lock, Ability.TIME_STOP);
        return owner.transaction.primary();
    }

    public static Execution commit(AbilityRequest request) {
        var player = request.player();
        if (!player.server.isSameThread() || !player.isAlive() || player.isRemoved() || player.isSpectator()
                || !request.dimension().equals(player.level().dimension()) || request.requestId() <= 0) return null;
        Owner owner = OWNERS.get(player.getUUID());
        if (owner == null || (owner.player != player && owner.transaction == null)) {
            owner = new Owner(player);
            OWNERS.put(player.getUUID(), owner);
        }
        if (owner.player != player || owner.cleanupDepth != 0 || request.requestId() <= owner.lastRequest) return null;
        owner.lastRequest = request.requestId();
        if (!request.cooldownReady()) return reject(request, "COOLDOWN");

        // Only retry a completed settlement. A running execution still owns the player and its locked balance.
        settle(owner);

        Ability ability = request.ability();
        Execution execution;
        if (request.parent() != null) {
            var transaction = owner.transaction;
            if (transaction == null || !transaction.dimension().equals(request.dimension())) return reject(request, "SOURCE");
            execution = transaction.derive(request.requestId(), ability, request.parent());
            if (execution == null) return reject(request, "DERIVED_QUALIFICATION");
        } else {
            if (owner.transaction != null) return reject(request, "ACTIVE_TRANSACTION");
            var lock = ServerRating.tryLockAbility(player, request.requestId(), ability.permission(), ability.cost(), true);
            if (lock == null) return reject(request, "RATING_QUALIFICATION");
            owner.transaction = new AbilityTransaction(player.getUUID(), request.dimension(), lock, ability);
            execution = owner.transaction.primary();
        }
        var transaction = execution.transaction();
        CombatDiagnostics.log("ability commit player={} transaction={} execution={} ability={} tick={} rank={} lockedScore={} cost={}",
                player.getUUID(), transaction.id(), execution.executionId(), ability, transaction.startingTick(),
                transaction.lockedEffectiveRank(), transaction.lockedScore(), ability.cost());
        return execution;
    }

    private static Execution reject(AbilityRequest request, String reason) {
        CombatDiagnostics.log("ability reject player={} request={} ability={} reason={}",
                request.player().getUUID(), request.requestId(), request.ability(), reason);
        return null;
    }

    /** Called only when the executor has actually applied protection, movement, control or damage. */
    public static void benefit(Execution execution) {
        var owner = find(execution);
        if (owner != null) owner.transaction.benefit(execution);
    }

    public static boolean ownsExecution(ServerPlayer player, Execution execution, Ability ability) {
        if (!player.server.isSameThread()) return false;
        var owner = find(execution);
        return owner != null && owner.player == player && owner.termination == null
                && execution.open() && execution.ability() == ability
                && execution.transaction().dimension().equals(player.level().dimension())
                && ServerRating.ownsAbilityLock(player, owner.transaction.lock());
    }

    /** A non-consuming eligibility check during a held gesture. The executor still commits normally. */
    public static boolean canConfirm(ServerPlayer player, Ability ability, Execution parent) {
        if (parent != null) return ownsExecution(player, parent, parent.ability()) && parent.transaction().canDerive(ability, parent);
        var owner = find(player);
        var rating = ServerRating.snapshot(player);
        return (owner == null || owner.transaction == null) && rating.emergencyGeneration() == 0
                && rating.effectiveRank().permits(ability.permission()) && rating.canAfford(ability.cost());
    }

    public static int committedPresentationCost(ServerPlayer player) {
        var owner = find(player);
        if (owner == null || owner.termination != null || owner.transaction == null) return 0;
        var transaction = owner.transaction;
        var phase = transaction.phase();
        return transaction.emergencyGeneration() == 0 && phase != Phase.FINISHED && phase != Phase.SETTLED
                ? transaction.highestCost() : 0;
    }

    public static boolean claimDirectDamage(ServerPlayer player, Execution execution, Ability ability, UUID target) {
        return ownsExecution(player, execution, ability) && execution.claimDirectDamage(target);
    }

    /** Registers cleanup of this exact execution for lifecycle aborts and technical failures. */
    public static void onAbort(Execution execution, Runnable cleanup) {
        var owner = find(execution);
        if (owner != null) owner.transaction.onAbort(execution, cleanup);
    }

    /** A normal completion includes a whiff, voluntary cancel, or a target lost after commitment. */
    public static boolean finish(Execution execution) {
        return complete(execution, Completion.NORMAL, null);
    }

    public static boolean fail(Execution execution) {
        return fail(execution, null);
    }

    public static boolean fail(Execution execution, Throwable failure) {
        return complete(execution, Completion.TECHNICAL_FAILURE, failure);
    }

    private static boolean complete(Execution execution, Completion completion, Throwable failure) {
        var owner = find(execution);
        if (owner == null || !execution.open()) return false;
        if (((LivingEntityDamageAccess) owner.player).combatprototype$isDeathStarted()) return terminate(owner.player, Termination.DEATH);
        var transaction = owner.transaction;
        if (!transaction.close(execution, completion)) return false;
        var cleanup = transaction.takeCleanup(execution);
        CombatDiagnostics.log("ability execution end player={} transaction={} execution={} ability={} result={} benefited={} phase={}",
                owner.player.getUUID(), transaction.id(), execution.executionId(), execution.ability(), completion,
                execution.benefited(), transaction.phase());
        if (failure != null) LogUtils.getLogger().warn("Ability execution {} failed", execution.executionId(), failure);
        boolean retry = false;
        if (completion == Completion.TECHNICAL_FAILURE) {
            owner.cleanupDepth++;
            try {
                runCleanup(execution, cleanup);
            } finally {
                owner.cleanupDepth--;
                retry = transaction.retryEmergencyDerived(execution);
                settle(owner);
            }
        } else settle(owner);
        if (!retry && execution != transaction.primary() && transaction.emergencyGeneration() != 0)
            TimeStopManager.emergencyExecutionEnded(owner.player, transaction.emergencyGeneration(), execution);
        return true;
    }

    /** Ends the ordinary transaction before lifecycle changes or Ticket 15 installs its owned overlay. */
    public static boolean terminate(ServerPlayer player, Termination reason) {
        if (!player.server.isSameThread()) return false;
        Objects.requireNonNull(reason);
        var owner = find(player);
        if (owner == null || owner.transaction == null) return false;
        if (owner.termination != null) {
            settle(owner);
            return false;
        }
        owner.termination = reason;
        var transaction = owner.transaction;
        var primary = transaction.primary();
        var derived = transaction.derived();
        var primaryCleanup = closeForAbort(transaction, primary);
        var derivedCleanup = closeForAbort(transaction, derived);
        owner.cleanupDepth++;
        try {
            runCleanup(derived, derivedCleanup);
        } finally {
            try {
                runCleanup(primary, primaryCleanup);
            } finally {
                owner.cleanupDepth--;
                settle(owner);
            }
        }
        return true;
    }

    private static Runnable closeForAbort(AbilityTransaction transaction, Execution execution) {
        return transaction.close(execution, Completion.NORMAL) ? transaction.takeCleanup(execution) : null;
    }

    private static void runCleanup(Execution execution, Runnable cleanup) {
        if (cleanup == null) return;
        try {
            cleanup.run();
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("Ability cleanup {} failed", execution.executionId(), failure);
        }
    }

    private static void settle(Owner owner) {
        var transaction = owner.transaction;
        if (owner.cleanupDepth != 0 || transaction == null || transaction.phase() != Phase.FINISHED) return;
        boolean death = owner.termination == Termination.DEATH;
        int cost = death || transaction.emergencyGeneration() != 0 ? 0 : transaction.highestCost();
        boolean settled = ServerRating.settleAbility(owner.player, transaction.lock(), cost, death);
        if (!settled && ServerRating.ownsAbilityLock(owner.player, transaction.lock())) {
            LogUtils.getLogger().error("Unable to settle active ability {}; retaining its exact lock", transaction.id());
            return;
        }
        transaction.settle();
        var reason = owner.termination;
        owner.transaction = null;
        owner.termination = null;
        CombatDiagnostics.log("ability settlement player={} transaction={} fee={} hurtPenalty={} remaining={} reason={} applied={}",
                owner.player.getUUID(), transaction.id(), cost, transaction.validHurtPenalty(), ServerRating.score(owner.player),
                reason == null ? "EXECUTION_END" : reason, settled);
    }

    public static void discardPlayer(ServerPlayer player, Termination reason) {
        if (!player.server.isSameThread()) return;
        var owner = find(player);
        if (owner == null) return;
        try {
            terminate(player, reason);
        } finally {
            if (owner.transaction == null) OWNERS.remove(player.getUUID(), owner);
        }
    }

    @SubscribeEvent public static void stopping(ServerStoppingEvent event) { stop(event.getServer()); }

    private static void stop(MinecraftServer server) {
        for (var owner : List.copyOf(OWNERS.values())) {
            if (owner.player.server == server) discardPlayer(owner.player, Termination.SERVER_STOP);
        }
    }

    private static Owner find(ServerPlayer player) {
        var owner = OWNERS.get(player.getUUID());
        return owner != null && owner.player == player ? owner : null;
    }

    private static Owner find(Execution execution) {
        if (execution == null) return null;
        var owner = OWNERS.get(execution.transaction().player());
        return owner != null && owner.player.server.isSameThread() && owner.transaction == execution.transaction() ? owner : null;
    }

    private AbilityTransactions() {}
}
