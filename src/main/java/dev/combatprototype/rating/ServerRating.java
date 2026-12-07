package dev.combatprototype.rating;

import dev.combatprototype.CombatMod;
import dev.combatprototype.mixin.LivingEntityDamageAccess;
import dev.combatprototype.ability.AbilityTransactions;
import dev.combatprototype.ability.AbilityTransactions.Termination;
import dev.combatprototype.attack.CombatDiagnostics;
import dev.combatprototype.attack.CombatHitScope;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.OrdinaryActionEvent;
import dev.combatprototype.defense.BStepManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.network.CombatPresentationPayload;
import dev.combatprototype.network.CombatPresentationSync;
import dev.combatprototype.rating.RatingProgression.AbilityLock;
import dev.combatprototype.rating.RatingProgression.Commitment;
import dev.combatprototype.rating.RatingProgression.Settlement;
import dev.combatprototype.rating.RatingProgression.Snapshot;
import dev.combatprototype.threat.ThreatEvent;
import dev.combatprototype.threat.ThreatEvents;
import dev.combatprototype.threat.ThreatLedger;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static dev.combatprototype.rating.RatingRules.Move;

@EventBusSubscriber(modid = CombatMod.ID)
public final class ServerRating {
    public enum Pause { RATING_TRANSITION, UNINTERACTIVE_BOSS, ADVANCED_TRANSACTION }

    private record Entry(ServerPlayer player, RatingProgression progression, RatingLedger ledger, EnumSet<Pause> pauses) {
        Entry(ServerPlayer player, RatingProgression progression) {
            this(player, progression, new RatingLedger(progression), EnumSet.noneOf(Pause.class));
        }
    }

    private static final Map<UUID, Entry> ENTRIES = new HashMap<>();

    public static double score(ServerPlayer player) {
        var entry = find(player);
        if (entry == null) return 0;
        return entry.progression.emergency() ? RatingRules.MAX_SCORE : entry.ledger.score();
    }

    /** Read all of the current permission and HUD fields from the same server tick. */
    public static Snapshot snapshot(ServerPlayer player) {
        if (!player.server.isSameThread()) throw new IllegalStateException("Rating snapshot requires the server thread");
        var entry = find(player);
        var progression = entry == null ? new RatingProgression(RatingTopLock.load(player.getPersistentData())) : entry.progression;
        return progression.snapshot(tick(player));
    }

    /** Commits an ordinary transaction after the owning skill has validated its cooldown. */
    public static Commitment tryCommit(ServerPlayer player, long transactionId, RatingRank.Permission permission,
                                       int costPoints, boolean cooldownReady) {
        requireActive(player);
        var entry = entry(player);
        long now = tick(player);
        var before = entry.progression.snapshot(now);
        var commitment = entry.progression.tryCommit(now, transactionId, permission, costPoints, cooldownReady);
        if (commitment != null) {
            entry.ledger.interval().advanced(now);
            recordBoundary(entry, before, "commit");
            CombatDiagnostics.log("rating commitment player={} transaction={} permission={} cost={} eligibilityUnits={} snapshot={}",
                    player.getUUID(), transactionId, permission, costPoints, commitment.eligibilityUnits(), commitment.qualification());
        }
        return commitment;
    }

    /** Only the current commitment may settle, including when its original permission has since expired. */
    public static boolean settle(ServerPlayer player, Commitment commitment, Settlement settlement) {
        if (!active(player)) return false;
        var entry = find(player);
        if (entry == null || commitment == null || settlement == null) return false;
        var before = entry.progression.snapshot(tick(player));
        if (!entry.progression.settle(before.tick(), commitment, settlement)) return false;
        entry.ledger.interval().advanced(before.tick());
        recordBoundary(entry, before, "settle");
        CombatDiagnostics.log("rating settlement player={} tick={} transaction={} result={}",
                player.getUUID(), before.tick(), commitment.transactionId(), settlement);
        if (settlement == Settlement.CONSUMED) RatingPresentation.paid(player, before, commitment.costPoints());
        return true;
    }

    /** The advanced coordinator owns this lock until its primary and optional derived execution finish. */
    public static AbilityLock tryLockAbility(ServerPlayer player, long transactionId, RatingRank.Permission permission,
                                            int costPoints, boolean cooldownReady) {
        requireActive(player);
        var entry = entry(player);
        long now = tick(player);
        var before = entry.progression.snapshot(now);
        var lock = entry.progression.tryLockAbility(now, transactionId, permission, costPoints, cooldownReady);
        if (lock != null) {
            entry.ledger.interval().advanced(now);
            recordBoundary(entry, before, "ability_commit");
        }
        return lock;
    }

    /** Settlement during lifecycle cleanup can run after the player is no longer able to act. */
    public static boolean settleAbility(ServerPlayer player, AbilityLock lock, int costPoints, boolean death) {
        if (!player.server.isSameThread()) return false;
        var entry = find(player);
        if (entry == null) return false;
        var before = entry.progression.snapshot(tick(player));
        if (!entry.progression.settleAbility(before.tick(), lock, costPoints, death)) return false;
        entry.ledger.interval().advanced(before.tick());
        if (death) entry.ledger.clear();
        recordBoundary(entry, before, death ? "ability_death" : "ability_settle");
        if (!death) RatingPresentation.paid(player, before, costPoints);
        return true;
    }

    public static boolean ownsAbilityLock(ServerPlayer player, AbilityLock lock) {
        var entry = player.server.isSameThread() ? find(player) : null;
        return entry != null && entry.progression.ownsAbilityLock(lock);
    }

    public static boolean enterEmergency(ServerPlayer player, long generation) {
        return enterEmergency(player, generation, false);
    }

    public static boolean canEnterEmergency(ServerPlayer player, long generation, boolean lethal) {
        return player.server.isSameThread() && !player.isRemoved() && !player.isSpectator() && generation > 0
                && !((LivingEntityDamageAccess) player).combatprototype$isDeathStarted()
                && (player.isAlive() || lethal && player.getHealth() == 0)
                && entry(player).progression.acceptsEmergency(generation);
    }

    public static boolean enterEmergency(ServerPlayer player, long generation, boolean lethal) {
        if (!canEnterEmergency(player, generation, lethal)) return false;
        var entry = entry(player);
        var before = entry.progression.snapshot(tick(player));
        if (!entry.progression.enterEmergency(generation)) return false;
        entry.ledger.interval().advanced(before.tick());
        entry.ledger.resetActivity();
        recordBoundary(entry, before, "emergency_enter");
        return true;
    }

    public static boolean exitEmergency(ServerPlayer player, long generation) {
        if (!player.server.isSameThread()) return false;
        var entry = find(player);
        if (entry == null) return false;
        var before = entry.progression.snapshot(tick(player));
        if (!entry.progression.exitEmergency(generation)) return false;
        entry.ledger.interval().advanced(before.tick());
        entry.ledger.resetActivity();
        recordBoundary(entry, before, "emergency_exit");
        return true;
    }

    public static AbilityLock lockEmergencyAbility(ServerPlayer player, long transactionId, long generation) {
        var entry = player.server.isSameThread() && !player.isRemoved() && !player.isSpectator()
                && !((LivingEntityDamageAccess) player).combatprototype$isDeathStarted() ? find(player) : null;
        return entry == null ? null : entry.progression.lockEmergencyAbility(tick(player), transactionId, generation);
    }

    @SubscribeEvent public static void committed(OrdinaryActionEvent.Committed event) {
        var action = event.action;
        var player = action.player();
        if (!active(player)) return;
        Move move = switch (action.route()) {
            case SWORD_COMPAT, CHARGED_SWORD_COMPAT -> Move.SWORD_SWEEP;
            case CHARGED_FIST -> Move.CHARGED_FIST;
            case FIST -> switch (action.punch()) {
                case NEUTRAL -> Move.NEUTRAL_FIST;
                case FORWARD -> Move.FORWARD_FIST;
                case LEFT, RIGHT -> Move.SIDE_FIST;
                case BACK -> Move.BACK_FIST;
                case SPRINT -> Move.SPRINT_FIST;
                case CHARGED -> Move.CHARGED_FIST;
            };
        };
        var entry = entry(player);
        double base = move == Move.CHARGED_FIST ? action.baseScore() : move.base;
        boolean advanced = advanced(entry);
        if (entry.ledger.beginAttack(action.attackId(), move, base, action.ratingBoosted(), advanced).outcome()
                == RatingLedger.Outcome.PENDING) {
            if (advanced) entry.ledger.interval().advanced(tick(player));
            else entry.ledger.interval().commit(tick(player));
        }
    }

    public static boolean canReinforce(ServerPlayer player, long attackId) {
        var entry = find(player);
        return entry != null && active(player) && !advanced(entry) && entry.ledger.canReinforce(attackId);
    }

    @SubscribeEvent public static void resolved(OrdinaryActionEvent.Resolved event) {
        var player = event.action.player();
        var entry = find(player);
        if (entry == null || !active(player)) return;
        var result = entry.ledger.contact(tick(player), event.action.attackId(), event.target, event.phase,
                event.effective, advanced(entry));
        if (event.reinforcementId > 0 && result.outcome() == RatingLedger.Outcome.PENDING) {
            var before = entry.progression.snapshot(tick(player));
            var credit = entry.ledger.creditStepReinforcement(before.tick(), event.action.attackId());
            recordBoundary(entry, before, "b_step_reinforcement");
            CombatDiagnostics.log("b step reinforcement player={} attack={} token={} scoreDelta={}",
                    player.getUUID(), event.action.attackId(), event.reinforcementId, credit.delta());
            publishSettledChange(entry, before, credit, "b_step_reinforcement", event.reinforcementId);
        }
        CombatDiagnostics.log("rating contact attack={} target={} phase={} effective={} result={}",
                event.action.attackId(), event.target, event.phase, event.effective, result.outcome());
    }

    @SubscribeEvent public static void finished(OrdinaryActionEvent.Finished event) {
        var player = event.action.player();
        var entry = find(player);
        if (entry == null || !active(player)) return;
        var before = entry.progression.snapshot(tick(player));
        var result = entry.ledger.finishAttack(before.tick(), event.action.attackId());
        recordBoundary(entry, before, "attack");
        CombatDiagnostics.log("rating result attack={} result={} scoreDelta={} balance={}",
                event.action.attackId(), result.outcome(), result.delta(), result.balance());
        publishSettledChange(entry, before, result, "ordinary_attack", -1);
    }

    public static void healthLost(ServerPlayer player, DamageSource source, double healthLost, double maxHealth) {
        if (!player.server.isSameThread() || player.isRemoved() || player.isSpectator()
                || RatingRules.damagePenalty(healthLost, maxHealth) == 0 || !hostile(player, source)) return;
        var entry = find(player);
        long sequence = PerfectCounterattack.nextActionId();
        double delta = 0;
        double deferred = 0;
        if (entry != null && !entry.progression.emergency()) {
            var before = entry.progression.snapshot(tick(player));
            var previousDeferred = entry.progression.pendingAbilityHurt();
            var result = entry.ledger.damage(before.tick(), sequence, true, healthLost, maxHealth);
            delta = result.delta();
            deferred = entry.progression.pendingAbilityHurt() - previousDeferred;
            recordBoundary(entry, before, "hostile_damage");
            publishSettledChange(entry, before, result, "hostile_damage", -1);
        }
        CombatDiagnostics.log("rating damage event={} player={} source={} healthLost={} maxHealth={} scoreDelta={} deferredPenalty={}",
                sequence, player.getUUID(), source.getMsgId(), healthLost, maxHealth, delta, deferred);
        NeoForge.EVENT_BUS.post(new HostileHealthLossEvent(player, sequence, source, healthLost, maxHealth));
    }

    public static void legacyDefense(ServerPlayer player, DamageSource source) {
        if (hostile(player, source) && active(player))
            entry(player).ledger.defense(tick(player), PerfectCounterattack.nextActionId(), false, false);
    }

    public static RatingLedger.Change basicParry(ServerPlayer player, long sequence) {
        requireActive(player);
        var entry = entry(player);
        var before = entry.progression.snapshot(tick(player));
        var result = entry.ledger.defense(before.tick(), sequence, true, entry.progression.transitioning());
        recordBoundary(entry, before, "basic_parry");
        publishSettledChange(entry, before, result, "basic_parry", -1);
        return result;
    }

    public static final class BasicParryReceipt {
        private final Entry owner;
        private final long startedAt;
        private boolean settled;

        private BasicParryReceipt(Entry owner, long startedAt) {
            this.owner = owner;
            this.startedAt = startedAt;
        }
    }

    public static BasicParryReceipt authorizeBasicParry(ServerPlayer player) {
        requireActive(player);
        var entry = entry(player);
        return entry.progression.permits(RatingRank.Permission.BASIC_PARRY) ? new BasicParryReceipt(entry, tick(player)) : null;
    }

    public static RatingLedger.Change basicParry(ServerPlayer player, long sequence, BasicParryReceipt receipt) {
        requireActive(player);
        var entry = find(player);
        long now = tick(player);
        if (receipt == null || receipt.settled || receipt.owner != entry || now < receipt.startedAt
                || now - receipt.startedAt >= ParryManager.BASIC_WINDOW_TICKS) return null;
        receipt.settled = true;
        var before = entry.progression.snapshot(now);
        var result = entry.ledger.authorizedBasicParry(now, sequence);
        recordBoundary(entry, before, "basic_parry");
        publishSettledChange(entry, before, result, "basic_parry", -1);
        return result;
    }

    public static RatingLedger.Change redeemDodge(ServerPlayer player, long sequence, int eligibleTicks, boolean extreme) {
        requireActive(player);
        var entry = entry(player);
        var before = entry.progression.snapshot(tick(player));
        var result = entry.ledger.redeemDodge(before.tick(), sequence, eligibleTicks, extreme, advanced(entry));
        recordBoundary(entry, before, "dodge");
        publishSettledChange(entry, before, result, "dodge", -1);
        return result;
    }

    public static void setPaused(ServerPlayer player, Pause reason, boolean paused) {
        requireActive(player);
        if (paused) {
            var entry = entry(player);
            entry.pauses.add(reason);
            if (reason == Pause.ADVANCED_TRANSACTION) entry.ledger.interval().advanced(tick(player));
        } else {
            var entry = find(player);
            if (entry != null) entry.pauses.remove(reason);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        var threats = ThreatEvents.ledger(event.getServer());
        for (var level : event.getServer().getAllLevels()) {
            for (var player : level.players()) {
                if (find(player) == null && active(player) && !player.isCreative()
                        && (threats.credibleFor(player.getUUID(), level.dimension(), now)
                        || threats.previewBest(player.getUUID(), level.dimension(), now).isPresent())) entry(player);
            }
        }
        for (var entry : List.copyOf(ENTRIES.values())) {
            if (entry.player.server != event.getServer() || !entry.player.isAlive() || entry.player.isRemoved()) continue;
            var before = entry.progression.snapshot(now);
            boolean advanced = advanced(entry);
            if (advanced) entry.ledger.interval().advanced(now);
            boolean bossPaused = entry.pauses.contains(Pause.UNINTERACTIVE_BOSS);
            boolean inactive = entry.player.isSpectator() || entry.player.isCreative();
            var threat = finishDodgeTick(entry, threats, before, bossPaused, inactive);
            bossPaused &= threat == DodgeInterval.Threat.NONE;
            boolean pauseDecay = entry.progression.pausesDecay() || bossPaused || advanced || entry.player.isSpectator()
                    || entry.pauses.contains(Pause.RATING_TRANSITION);
            entry.progression.maintain(now, !advanced && bossPaused);
            entry.ledger.endTick(now, pauseDecay);
            recordBoundary(entry, before, "maintenance");
            if (now == entry.progression.topLockUntil() && now > 0) {
                CombatDiagnostics.log("rating top lock expired player={} tick={}", entry.player.getUUID(), now);
            }
        }
        for (var player : event.getServer().getPlayerList().getPlayers()) RatingPresentation.sync(player);
    }

    static RatingRank committedLanding(ServerPlayer player) {
        var entry = find(player);
        if (entry == null) return null;
        int cost = entry.progression.abilityLocked() ? AbilityTransactions.committedPresentationCost(player)
                : entry.progression.ordinaryCommittedCost();
        return RatingPresentation.landing(entry.progression.projectedUnitsAfterAbilityHurt(), cost);
    }

    private static DodgeInterval.Threat finishDodgeTick(Entry entry, ThreatLedger threats, Snapshot before,
                                                        boolean bossPaused, boolean inactive) {
        ServerPlayer player = entry.player;
        long now = before.tick();
        if (!entry.ledger.interval().pending(now) || inactive) return DodgeInterval.Threat.NONE;
        var dimension = player.level().dimension();
        List<ThreatEvent.Avoidance> proofs = entry.ledger.interval().advancedOn(now) ? List.of()
                : threats.consumeAvoidances(player.getUUID(), dimension, now,
                        proof -> BStepManager.qualifies(player, proof, threats.event(proof.key()).orElse(null)));
        var strongest = proofs.stream().filter(proof -> proof.precision() == ThreatEvent.Precision.EXTREME)
                .findFirst().orElseGet(() -> proofs.isEmpty() ? null : proofs.getFirst());
        var threat = strongest != null ? strongest.precision() == ThreatEvent.Precision.EXTREME
                ? DodgeInterval.Threat.EXTREME_AVOIDANCE : DodgeInterval.Threat.NORMAL_AVOIDANCE
                : threats.credibleFor(player.getUUID(), dimension, now) ? DodgeInterval.Threat.CREDIBLE : DodgeInterval.Threat.NONE;
        var reward = entry.ledger.finishCombatTick(now, threat, bossPaused, () -> BStepManager.clearReinforcement(player));
        publishSettledChange(entry, before, reward, "dodge", -1);
        if (strongest != null) {
            CombatDiagnostics.log("interval dodge player={} key={} tick={} precision={} scoreDelta={}",
                    player.getUUID(), strongest.key(), now, strongest.precision(), reward.delta());
            for (var proof : proofs) {
                if (BStepManager.confirm(player, proof, threats.event(proof.key()).orElse(null))) break;
            }
        }
        return threat;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void teleport(EntityTeleportEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !EvasiveEffects.isInternalMovement(player)) clearInterval(player);
    }

    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            AbilityTransactions.terminate(player, Termination.DIMENSION_CHANGE);
            clearInterval(player);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clearInterval(player);
    }

    private static void clearInterval(ServerPlayer player) {
        var entry = find(player);
        if (entry != null) entry.ledger.interval().clear();
    }

    public static void deathCommitted(ServerPlayer player, DamageSource source) {
        CombatHitScope.flushRatingHealthLoss(player, source);
        AbilityTransactions.terminate(player, Termination.DEATH);
        var entry = find(player);
        if (entry != null) {
            var before = entry.progression.snapshot(tick(player));
            entry.ledger.clear();
            entry.pauses.clear();
            recordBoundary(entry, before, "death");
        }
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            AbilityTransactions.discardPlayer(player, Termination.LOGOUT);
            RatingPresentation.remove(player);
            remove(player);
        }
    }

    @SubscribeEvent public static void clone(PlayerEvent.Clone event) {
        if (!(event.getOriginal() instanceof ServerPlayer previous) || !(event.getEntity() instanceof ServerPlayer current)) return;
        RatingPresentation.remove(previous);
        AbilityTransactions.discardPlayer(previous, event.isWasDeath() ? Termination.DEATH : Termination.PLAYER_REPLACED);
        var entry = find(previous);
        if (entry == null) return;
        if (event.isWasDeath()) remove(previous);
        else {
            entry.ledger.discardOpenAttacks();
            ENTRIES.put(current.getUUID(), new Entry(current, entry.progression, entry.ledger, EnumSet.noneOf(Pause.class)));
        }
    }

    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        ENTRIES.values().removeIf(entry -> entry.player.server == event.getServer());
    }

    private static boolean hostile(ServerPlayer player, DamageSource source) {
        var cause = source.getEntity() == null ? source.getDirectEntity() : source.getEntity();
        return cause instanceof LivingEntity living && CombatTargets.permitsCombatCredit(player, living);
    }

    private static Entry find(ServerPlayer player) {
        var entry = ENTRIES.get(player.getUUID());
        return entry != null && entry.player == player ? entry : null;
    }

    private static Entry entry(ServerPlayer player) {
        var entry = find(player);
        if (entry != null) return entry;
        var created = new Entry(player, new RatingProgression(RatingTopLock.load(player.getPersistentData())));
        ENTRIES.put(player.getUUID(), created);
        return created;
    }

    private static void remove(ServerPlayer player) {
        var entry = find(player);
        if (entry != null) ENTRIES.remove(player.getUUID(), entry);
    }

    private static void recordBoundary(Entry entry, Snapshot before, String cause) {
        var after = entry.progression.snapshot(before.tick());
        if (after.topLockUntil() > 0 && after.topLockUntil() != before.topLockUntil()) {
            RatingTopLock.save(entry.player.getPersistentData(), after.topLockUntil());
            entry.ledger.resetActivity();
        }
        if (after.effectiveRank() != before.effectiveRank()
                || after.transitionEndsAt() != before.transitionEndsAt()
                || (after.sssDeadline() < 0) != (before.sssDeadline() < 0)
                || after.expiryPending() != before.expiryPending()
                || after.topLockUntil() != before.topLockUntil()
                || after.emergencyGeneration() != before.emergencyGeneration()) {
            CombatDiagnostics.log("rating boundary player={} cause={} before={} after={}",
                    entry.player.getUUID(), cause, before, after);
        }
    }

    private static void publishSettledChange(Entry entry, Snapshot before, RatingLedger.Change change, String cause,
                                             long reinforcementId) {
        if (change.outcome() != RatingLedger.Outcome.ACCEPTED || change.deltaUnits() == 0
                || before.emergencyGeneration() != 0) return;
        var after = entry.progression.snapshot(before.tick());
        int settledDelta = after.settledUnits() - before.settledUnits();
        if (after.emergencyGeneration() == 0 && after.resourceSequence() == before.resourceSequence() + 1
                && settledDelta == change.deltaUnits()) {
            CombatPresentationSync.sendOwner(entry.player, subject -> new CombatPresentationPayload.Score(
                    subject, after.resourceSequence(), cause, settledDelta, "settled", reinforcementId));
        }
    }

    private static long tick(ServerPlayer player) { return ParryManager.clock(player); }

    private static boolean active(ServerPlayer player) {
        return player.server.isSameThread() && player.isAlive() && !player.isRemoved() && !player.isSpectator();
    }

    private static boolean advanced(Entry entry) {
        return entry.progression.committed() || entry.progression.emergency()
                || entry.pauses.contains(Pause.ADVANCED_TRANSACTION) || CombatStatus.hasActionSession(entry.player)
                || TimeStopManager.hasOwnedSession(entry.player);
    }

    private static void requireActive(ServerPlayer player) {
        if (!active(player)) throw new IllegalStateException("Rating event requires a live server player on the server thread");
    }

    private ServerRating() {}
}
