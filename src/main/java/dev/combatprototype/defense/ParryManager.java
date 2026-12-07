package dev.combatprototype.defense;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.CombatDiagnostics;
import dev.combatprototype.attack.CombatHitScope;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import dev.combatprototype.mixin.LivingEffectRemovalAccess;
import dev.combatprototype.network.CombatPresentationPayload;
import dev.combatprototype.network.CombatPresentationSync;
import dev.combatprototype.network.CombatPresentationSync.ActionPhase;
import dev.combatprototype.network.CounterStopStatePayload;
import dev.combatprototype.network.OwnerPresentationReceipts;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.network.ParryStatePayload;
import dev.combatprototype.rating.RatingLedger;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.threat.RedEyeThreats;
import dev.combatprototype.threat.ThreatEvent;
import dev.combatprototype.threat.ThreatEvents;
import dev.combatprototype.threat.VanillaThreats;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ExplosionKnockbackEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.slf4j.Logger;

/** Server-owned decision transaction for live and measured, bounded historical parries. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class ParryManager {
    public static final int BASIC_WINDOW_TICKS = BasicParryTiming.WINDOW_TICKS;
    private static final int BASIC_CONFIRM_POSE_TICKS = 4;
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<UUID, Entry> PLAYERS = new HashMap<>();
    private record DisconnectedCooldown(long readyAt, long refundUntil, long basicReadyAt) {}
    private static final Map<UUID, DisconnectedCooldown> DISCONNECTED_COOLDOWNS = new HashMap<>();
    private static final class Entry {
        ServerPlayer player;
        ResourceKey<Level> dimension;
        final ParryTimeline timeline;
        final int windowLast;
        final BasicParryTiming basic = new BasicParryTiming();
        final Map<Projectile, Boolean> parriedProjectiles = new WeakHashMap<>();
        final Set<Long> parriedRedEye = new HashSet<>();
        ServerRating.BasicParryReceipt basicReceipt;
        ActionPhase basicAction, ordinaryAction;
        long basicToken, redEyeDecisionTick = -1;
        ParryEffects.RunningEffect effect;
        byte syncedState = -1;
        Entry(ServerPlayer player) {
            this.player = player; dimension = player.level().dimension();
            int first = CombatConfig.PARRY_TIME_STOP_LAST_TICK.get(), second = CombatConfig.PARRY_PHASE_LAST_TICK.get(), last = CombatConfig.PARRY_WINDOW_LAST_TICK.get();
            if (first >= second || second >= last) { first = 2; second = 13; last = 30; }
            windowLast = last;
            timeline = new ParryTimeline(first, second, last, CombatConfig.PARRY_FAILURE_COOLDOWN.get(),
                    CombatConfig.TIME_STOP_SUCCESS_COOLDOWN.get(), CombatConfig.PHASE_SUCCESS_COOLDOWN.get(), CombatConfig.DODGE_SUCCESS_COOLDOWN.get());
        }
    }
    /** One monotonic world-game clock across dimensions, independent of day time and wall time. */
    public static long clock(ServerPlayer player) { return player.server.overworld().getGameTime(); }
    public static ParryTimeline timeline(ServerPlayer player) { return entry(player).timeline; }

    /** Credited only where the real death has committed, once per life, and only to its damage owner. */
    public static void creditDeath(LivingEntity victim, DamageSource source) {
        if (victim.level().isClientSide || !(source.getEntity() instanceof ServerPlayer killer)
                || !CombatTargets.permitsCombatCredit(killer, victim)) return;
        boolean pvp = victim instanceof ServerPlayer;
        if (!pvp && !(victim.getMaxHealth() >= CombatConfig.PARRY_KILL_MIN_HEALTH.get())) return;
        Entry current = PLAYERS.get(killer.getUUID());
        if (current != null && current.player == killer && current.dimension == killer.level().dimension()
                && current.timeline.refundKill(clock(killer), CombatConfig.PARRY_KILL_REFUND_TICKS.get(), pvp)) sync(current);
    }

    public static int ordinaryBalance(ServerPlayer player) {
        long now = clock(player);
        var current = entry(player);
        return Math.max(current.basic.cooldownRemaining(now),
                Math.max(current.timeline.ordinaryBalance(now), ordinaryPenalty(player, now)));
    }

    private static int ordinaryPenalty(ServerPlayer player, long now) {
        return CounterStopCooldowns.get(player.server).ordinary(player.getUUID(), now);
    }

    public static int counterCooldownRemaining(ServerPlayer player) {
        return CounterStopCooldowns.get(player.server).independent(player.getUUID(), clock(player));
    }

    static boolean canReceiveCounter(ServerPlayer player) {
        var entry = entry(player);
        var timeline = entry.timeline;
        long now = clock(player);
        timeline.advance(now);
        return timeline.state() != ParryTimeline.State.ACTIVE && timeline.state() != ParryTimeline.State.ACTIVATING
                && !entry.basic.window(now) && !entry.basic.phased(now) && !EvasiveEffects.isPerfectPhased(player)
                && ordinaryBalance(player) == 0 && counterCooldownRemaining(player) == 0;
    }

    /** Equipment routing is shared by client prediction and the authoritative receipt check. */
    public static boolean isParryUseItem(ItemStack item) {
        return WeaponClassifier.classify(item) != ChargeKind.NONE || AxeDefense.isAxe(item);
    }

    static boolean canUseCounterInput(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.isCreative()
                && player.containerMenu == player.inventoryMenu && !player.isUsingItem() && !player.isSleeping()
                && !StunManager.isStunned(player) && !CombatStatus.hasActionSession(player) && isParryUseItem(player.getMainHandItem());
    }

    static void freezeChanged(ServerPlayer player) {
        if (player.level().isClientSide || !player.server.isSameThread()) return;
        Entry entry = PLAYERS.get(player.getUUID());
        long now = clock(player);
        boolean paused = TimeStopManager.pausesParry(player);
        CounterStopCooldowns.get(player.server).pause(player.getUUID(), now, paused);
        if (entry == null || entry.player != player) { syncCounter(player); return; }
        entry.timeline.pauseCooldown(now, paused);
        if (paused && EntityFreezeManager.isFrozen(player) && entry.timeline.state() == ParryTimeline.State.WINDOW)
            entry.timeline.clear();
        if (EntityFreezeManager.isFrozen(player)) failBasic(entry, "frozen");
        sync(entry);
    }

    static boolean beginCounterEffect(ServerPlayer player, ParryEffects.RunningEffect effect, long now) {
        Entry entry = entry(player);
        if (!canReceiveCounter(player) || !entry.timeline.beginCounterEffect(now)) return false;
        entry.effect = effect;
        return true;
    }

    static void retireHandedOffEffect(ServerPlayer player, ParryEffects.RunningEffect effect) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || entry.effect != effect) return;
        entry.effect = null;
        entry.timeline.handOffEffect(clock(player));
    }

    static void confrontationEnded(MinecraftServer server, UUID id) {
        Entry entry = PLAYERS.get(id);
        ServerPlayer player = entry == null ? server.getPlayerList().getPlayer(id) : entry.player;
        long now = server.overworld().getGameTime();
        boolean paused = TimeStopManager.pausesParry(id, player);
        var saved = CounterStopCooldowns.get(server);
        saved.startPenalty(id, now, CombatConfig.COUNTER_STOP_COOLDOWN_TICKS.get(), paused);
        saved.pause(id, now, paused);
        DISCONNECTED_COOLDOWNS.remove(id);
        if (player != null) {
            entry = entry(player);
            entry.timeline.clear();
            entry.timeline.replaceCooldown(now, 0, false);
            entry.timeline.pauseCooldown(now, paused);
            sync(entry);
        }
    }
    /** A left press may consume its pending right-press window, while a committed effect remains active. */
    public static boolean cancelWindowForAttack(ServerPlayer player) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || !entry.dimension.equals(player.level().dimension())) return false;
        entry.timeline.advance(clock(player));
        if (entry.basic.window(clock(player))) {
            failBasic(entry, "attack_cancel");
            sync(entry);
            return true;
        }
        // The provider is resolving synchronously. Reject a nested attack rather than interrupt its transaction.
        if (entry.timeline.state() == ParryTimeline.State.ACTIVATING) return true;
        if (entry.timeline.state() != ParryTimeline.State.WINDOW) return false;
        entry.timeline.clear();
        endOrdinaryAction(entry, "attack_cancel");
        sync(entry);
        return true;
    }
    public static void attackExecuted(ServerPlayer player) {
        Entry entry = entry(player);
        if (entry.timeline.extendCooldown(clock(player), 20)) sync(entry);
    }
    static boolean clearCooldownForPerfectDodge(ServerPlayer player) {
        Entry entry = entry(player);
        long now = clock(player);
        boolean cleared = entry.timeline.clearCooldown(now)
                | CounterStopCooldowns.get(player.server).clearOrdinary(player.getUUID(), now);
        if (cleared) sync(entry);
        return cleared;
    }

    static void resetCooldowns(ServerPlayer player) {
        var entry = entry(player);
        long now = clock(player);
        var id = player.getUUID();
        var saved = CounterStopCooldowns.get(player.server);
        entry.timeline.resetCooldown(now);
        saved.clearOrdinary(id, now);
        saved.clearIndependent(id);
        DISCONNECTED_COOLDOWNS.remove(id);
        TimeStopManager.waivePendingCooldown(id);
        sync(entry);
    }
    public static boolean derivedStarted(ServerPlayer player, UUID source) { return derivedStarted(player,source,0); }
    public static boolean derivedStarted(ServerPlayer player, UUID source,int cost) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || entry.dimension != player.level().dimension()
                || entry.effect == null || source == null || !source.equals(entry.effect.sourceId())
                || !entry.effect.isActive()) return false;
        return entry.timeline.markDerived(entry.timeline.activeActivation(), clock(player),cost);
    }
    static void lateAmaterasu(ServerPlayer player,ParryTimeline.Activation activation) {
        var entry=PLAYERS.get(player.getUUID());
        if(entry!=null && entry.player==player && entry.timeline.lateCost(activation,clock(player),ParryCost.IGNITE)) sync(entry);
    }
    static boolean markBodyslamMiss(ServerPlayer player, UUID source) {
        Entry entry = PLAYERS.get(player.getUUID());
        return entry != null && entry.player == player && player.level().dimension() == entry.dimension
                && entry.effect != null && source.equals(entry.effect.sourceId()) && entry.effect.isActive()
                && entry.timeline.markBodyslamMiss(entry.timeline.activeActivation(), clock(player));
    }
    /** Real skill managers should call this on the server thread at their exact end transition. */
    public static boolean effectEnded(ServerPlayer player, ParryEffects.RunningEffect effect) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || entry.effect != effect || effect == null || effect.isActive()) return false;
        entry.effect = null;
        boolean ended = entry.timeline.effectEnded(clock(player));
        sync(entry);
        return ended;
    }
    private static Entry entry(ServerPlayer player) {
        Entry entry = PLAYERS.computeIfAbsent(player.getUUID(), id -> {
            var created = new Entry(player);
            var saved = DISCONNECTED_COOLDOWNS.remove(id);
            long now = clock(player);
            if (saved != null && saved.readyAt() > now)
                created.timeline.replaceCooldown(now, (int) (saved.readyAt() - now), (int) Math.max(0, saved.refundUntil() - now));
            if (saved != null) created.basic.restoreCooldown(saved.basicReadyAt());
            return created;
        });
        if (entry.player != player || entry.dimension != player.level().dimension()) {
            stopAndClear(entry);
            entry.player = player; entry.dimension = player.level().dimension();
        }
        entry.timeline.pauseCooldown(clock(player), TimeStopManager.pausesParry(player));
        return entry;
    }
    private static boolean qualified(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !StunManager.isStunned(player) && !CombatStatus.blocksActions(player)
                && !TimeStopManager.duelHoldsOrdinaryParry(player)
                && player.containerMenu == player.inventoryMenu && WeaponClassifier.classify(player.getMainHandItem()) != ChargeKind.NONE;
    }
    public static boolean eligibleForParry(ServerPlayer player) { return qualified(player); }

    private static boolean basicEligible(ServerPlayer player) {
        return qualified(player) && !player.isCreative() && !player.isUsingItem() && !player.isSleeping()
                && !AttackWindup.committed(player) && MicroDodgeManager.protectionRemaining(player) == 0
                && !(CombatConfig.SHIELD_PRIORITY.get() && WeaponClassifier.classify(player.getMainHandItem()) == ChargeKind.SWORD
                        && player.getOffhandItem().canPerformAction(ItemAbilities.SHIELD_BLOCK));
    }

    private static Entry current(ServerPlayer player) {
        Entry entry = PLAYERS.get(player.getUUID());
        return entry != null && entry.player == player && entry.dimension == player.level().dimension() ? entry : null;
    }

    public static boolean isOrdinaryPhased(Entity entity) {
        if (!(entity instanceof ServerPlayer player) || !player.isAlive() || player.isRemoved() || player.isSpectator()) return false;
        var entry = current(player);
        return entry != null && entry.basic.phased(clock(player));
    }

    public static boolean ordinaryPhaseProtects(Entity entity, DamageSource source) {
        return isOrdinaryPhased(entity) && phaseCovers(source);
    }

    public static boolean basicStartupProtects(ServerPlayer player, DamageSource source) {
        var entry = current(player);
        return entry != null && entry.basic.startup(clock(player)) && basicEligible(player) && phaseCovers(source);
    }

    private static boolean phaseCovers(DamageSource source) {
        return source != null && (!source.is(DamageTypes.FELL_OUT_OF_WORLD) || CombatConfig.PHASE_IMMUNE_VOID.get());
    }

    private static void failBasic(Entry entry, String reason) {
        if (!entry.basic.fail()) return;
        entry.basicReceipt = null;
        endBasicAction(entry, reason);
        CombatDiagnostics.log("basic parry failed player={} token={} reason={} tick={}",
                entry.player.getUUID(), entry.basicToken, reason, clock(entry.player));
    }

    private static boolean endOrdinaryPhase(Entry entry, long now, String reason) {
        if (!entry.basic.cancelPhase(now)) return false;
        endBasicAction(entry, reason);
        CombatDiagnostics.log("ordinary phase ended player={} reason={} tick={}", entry.player.getUUID(), reason, now);
        return true;
    }

    private static void endBasicAction(Entry entry, String reason) {
        var previous = entry.basicAction;
        entry.basicAction = null;
        CombatPresentationSync.transitionAction(entry.player, previous, null, reason);
    }

    private static void advanceBasic(Entry entry, long now) {
        if (entry.basicReceipt == null) return;
        if (!entry.basic.window(now)) failBasic(entry, "expired");
        else if (!basicEligible(entry.player)) failBasic(entry, "context");
    }
    /** A different use-key route still gives an already running time stop or phase its cancellation. */
    static boolean cancelOwnedEffectForUse(ServerPlayer player) {
        if (!isParryUseItem(player.getMainHandItem()) || EntityFreezeManager.isFrozen(player)) return false;
        if (BodyslamManager.isActorActive(player) || DimensionCutManager.isActorActive(player)) return true;
        var entry = current(player);
        if (entry != null && endOrdinaryPhase(entry, clock(player), "axe_use")) {
            sync(entry);
            return true;
        }
        if (EvasiveEffects.cancelPerfectPhase(player)) return true;
        if (!TimeStopManager.isOwnerActive(player) && !EvasiveEffects.isPhased(player)) return false;
        Entry current = PLAYERS.get(player.getUUID());
        if (current != null && current.player == player && current.effect != null) {
            if (stopEffect(current)) current.timeline.effectEnded(clock(player));
            sync(current);
        }
        return true;
    }
    public static void handle(ServerPlayer player, ParryInputPayload input) {
        if (!player.server.isSameThread() || input.token() <= 0 || input.clientGameTick() < 0
                || input.action() < ParryInputPayload.PRESS || input.action() > ParryInputPayload.COOLDOWN_PRESS) return;
        Entry entry = entry(player);
        long now = clock(player);
        entry.timeline.advance(now);
        advanceBasic(entry, now);
        if (input.action() == ParryInputPayload.CANCEL) {
            if (input.token() == entry.basicToken && entry.basic.window(now)) failBasic(entry, "input_cancel");
            if (input.token() == entry.timeline.lastToken() && entry.timeline.state() == ParryTimeline.State.WINDOW) {
                entry.timeline.clear();
                endOrdinaryAction(entry, "input_cancel");
            }
            sync(entry); return;
        }
        if (input.token() <= entry.timeline.lastToken()) return;
        if (TimeStopManager.hasEmergencySession(player)) {
            if (entry.timeline.consumePress(input.token(), now) && input.action() == ParryInputPayload.PRESS
                    && canUseCounterInput(player) && freshBasicInput(player, input, now)) {
                long pressedAt = ParryClockSync.ready(player) ? ParryClockSync.map(player, input.clockEpoch(), input.clientGameTick(), now,
                        CombatConfig.PARRY_MAX_LATE_TICKS.get(), CombatConfig.PARRY_FUTURE_TOLERANCE.get()).orElse(-1L) : now;
                TimeStopManager.handleEmergencyPress(player, pressedAt);
            }
            sync(entry);
            return;
        }
        if (BodyslamManager.isActorActive(player) || DimensionCutManager.isActorActive(player)) {
            if (entry.timeline.consumePress(input.token(), now))
                OwnerPresentationReceipts.rejected(player, "parry_input", "advanced_action");
            sync(entry);
            return;
        }
        if (EntityFreezeManager.isFrozen(player)) {
            if (entry.timeline.consumePress(input.token(), now) && TimeStopManager.openCounter(player, now))
                OwnerPresentationReceipts.accepted(player, "counter_time_stop");
            sync(entry);
            return;
        }
        boolean ordinaryItemUse = !isParryUseItem(player.getMainHandItem()) && !EvasiveEffects.isPhased(player) && !entry.basic.phased(now);
        boolean protectedDuel = TimeStopManager.duelHoldsOrdinaryParry(player) && !TimeStopManager.isOwnerActive(player);
        if (ordinaryItemUse || protectedDuel) {
            entry.timeline.consumePress(input.token(), now);
            sync(entry);
            return;
        }
        if (AttackWindup.committed(player)) {
            if (entry.timeline.consumePress(input.token(), now))
                OwnerPresentationReceipts.rejected(player, "parry_input", "attack_committed");
            sync(entry);
            return;
        }
        if (entry.basic.phased(now)) {
            if (entry.timeline.consumePress(input.token(), now) && player.isAlive() && !player.isRemoved()
                    && !player.isSpectator() && !StunManager.isStunned(player) && player.containerMenu == player.inventoryMenu
                    && endOrdinaryPhase(entry, now, "right_click"))
                OwnerPresentationReceipts.accepted(player, "ordinary_phase_cancel");
            sync(entry);
            return;
        }
        if (EvasiveEffects.isPerfectPhased(player)) {
            if (entry.timeline.consumePress(input.token(), now) && player.containerMenu == player.inventoryMenu
                    && !StunManager.isStunned(player) && EvasiveEffects.cancelPerfectPhase(player)) {
                OwnerPresentationReceipts.accepted(player, "perfect_phase_cancel");
                return;
            }
            sync(entry);
            return;
        }
        // Active cancellation owns this press before timestamp mapping or equipment eligibility.
        if (entry.timeline.state() == ParryTimeline.State.ACTIVE) {
            if (entry.timeline.press(input.token(), now) == ParryTimeline.PressResult.CANCEL_REQUESTED)
                stopActiveFromPress(entry, now);
            sync(entry); return;
        }
        var rank = ServerRating.snapshot(player);
        if (rank.effectiveRank().permits(RatingRank.Permission.TIME_STOP)) {
            if (entry.timeline.consumePress(input.token(), now) && rank.emergencyGeneration() == 0
                    && entry.timeline.state() != ParryTimeline.State.ACTIVATING
                    && !player.isPassenger() && ordinaryPenalty(player, now) == 0
                    && basicEligible(player) && freshBasicInput(player, input, now)) {
                if (startRatedTimeStop(entry, now)) OwnerPresentationReceipts.accepted(player, "time_stop");
                else OwnerPresentationReceipts.rejected(player, "time_stop", "unknown");
            }
            sync(entry);
            return;
        }
        if (rank.effectiveRank().permits(RatingRank.Permission.PERFECT_PHASE)) {
            if (entry.timeline.consumePress(input.token(), now) && entry.timeline.state() != ParryTimeline.State.ACTIVATING
                    && !TimeStopManager.hasOwnedSession(player) && !player.isPassenger() && basicEligible(player)
                    && freshBasicInput(player, input, now) && EvasiveEffects.startPerfectPhase(player) != null) {
                failBasic(entry, "perfect_phase");
                if (entry.timeline.state() == ParryTimeline.State.WINDOW) entry.timeline.clear();
                OwnerPresentationReceipts.accepted(player, "perfect_phase");
            }
            sync(entry);
            return;
        }
        boolean bStep = rank.effectiveRank().permits(RatingRank.Permission.STEP);
        if (bStep || BStepManager.protectionRemaining(player) > 0) {
            if (entry.timeline.consumePress(input.token(), now) && bStep && rank.emergencyGeneration() == 0
                    && !entry.basic.window(now) && entry.timeline.state() != ParryTimeline.State.WINDOW
                    && entry.timeline.state() != ParryTimeline.State.ACTIVATING
                    && !player.isPassenger() && !TimeStopManager.isOwnerActive(player)
                    && basicEligible(player) && freshBasicInput(player, input, now)
                    && BStepManager.tryStart(player, input.token(), input.forwardInput(), input.leftInput())) {
                AttackWindup.beforeUse(player);
                ChargeManager.cancel(player);
                BStepManager.publishStep(player, input.token());
                OwnerPresentationReceipts.accepted(player, "b_step");
            }
            sync(entry);
            return;
        }
        boolean lowRank = rank.effectiveRank().permits(RatingRank.Permission.BASIC_PARRY);
        if (lowRank || entry.basic.window(now) || entry.basic.cooldownRemaining(now) > 0) {
            if (entry.timeline.consumePress(input.token(), now) && lowRank
                    && entry.timeline.state() == ParryTimeline.State.IDLE && ordinaryPenalty(player, now) == 0
                    && !entry.basic.window(now)) {
                int cooldown = entry.basic.cooldownRemaining(now);
                if (cooldown > 0) OwnerPresentationReceipts.rejected(player, "basic_parry", "cooldown", now + cooldown);
                else if (cooldown == 0 && basicEligible(player) && freshBasicInput(player, input, now)) {
                    var receipt = ServerRating.authorizeBasicParry(player);
                    if (receipt != null && entry.basic.open(now)) {
                        entry.basicReceipt = receipt;
                        entry.basicToken = input.token();
                        AttackWindup.beforeUse(player);
                        ChargeManager.cancel(player);
                        entry.basicAction = new ActionPhase(entry.basicToken, "ux03_basic_parry", "guard", now,
                                now + entry.basic.windowRemaining(now));
                        CombatPresentationSync.startAction(player, entry.basicAction);
                        CombatDiagnostics.log("basic parry opened player={} token={} tick={}", player.getUUID(), entry.basicToken, now);
                        OwnerPresentationReceipts.accepted(player, "basic_parry");
                    }
                }
            }
            sync(entry);
            return;
        }
        ParryEligibilityHistory.observe(player);
        if (entry.timeline.state() == ParryTimeline.State.COOLDOWN || ordinaryPenalty(player, now) > 0
                || input.action()==ParryInputPayload.COOLDOWN_PRESS && !ChargeManager.isCharging(player)) {
            if (entry.timeline.consumePress(input.token(), now) && freshMicroInput(player, input, now)
                    && ordinaryBalance(player) > 0) ChargeManager.routePunchStep(player, input.leftInput());
            sync(entry);
            return;
        }
        long inputTick = now;
        boolean measured = false;
        if (ParryClockSync.ready(player)) {
            var mapped = ParryClockSync.map(player, input.clockEpoch(), input.clientGameTick(), now,
                    CombatConfig.PARRY_MAX_LATE_TICKS.get(), CombatConfig.PARRY_FUTURE_TOLERANCE.get());
            if (mapped.isEmpty() || !ParryEligibilityHistory.eligibleAt(player, mapped.getAsLong())) {
                // Consume a rejected fresh token without opening a new window.
                if (entry.timeline.press(input.token(), now) == ParryTimeline.PressResult.OPENED) entry.timeline.clear();
                sync(entry); return;
            }
            inputTick = mapped.getAsLong();
            measured = true;
        } else if (input.clockEpoch() != 0) {
            // A just-received probe may precede its reply. It grants no historical authority yet.
            if (input.clockEpoch() != ParryClockSync.epoch(player)) {
                if (entry.timeline.press(input.token(), now) == ParryTimeline.PressResult.OPENED) entry.timeline.clear();
                sync(entry); return;
            }
        }
        if (inputTick < CounterStopCooldowns.get(player.server).ordinaryReadyFrom(player.getUUID())) {
            entry.timeline.consumePress(input.token(), now);
            sync(entry);
            return;
        }
        ParryTimeline.PressResult result = entry.timeline.pressAt(input.token(), inputTick, now);
        if (result == ParryTimeline.PressResult.CANCEL_REQUESTED) {
            stopActiveFromPress(entry, now);
            sync(entry); return;
        }
        if (!qualified(player) && entry.timeline.state() == ParryTimeline.State.WINDOW) entry.timeline.clear();
        else if (result == ParryTimeline.PressResult.OPENED) {
            AttackWindup.beforeUse(player);
            ChargeManager.cancel(player);
            if (measured) compensate(entry, inputTick, now);
            OwnerPresentationReceipts.accepted(player, "ordinary_parry");
        }
        entry.timeline.advance(now);
        if (result == ParryTimeline.PressResult.OPENED && current(player) == entry) {
            var pose = ordinaryGuard(entry.timeline, input.token(), now);
            if (pose != null) {
                entry.ordinaryAction = pose;
                CombatPresentationSync.startAction(player, pose);
            }
        }
        sync(entry);
    }

    static ActionPhase ordinaryGuard(ParryTimeline timeline, long token, long now) {
        long remaining = timeline.windowRemaining(token, now);
        return remaining > 0 ? new ActionPhase(token, "ux03_ordinary_parry", "guard", now, now + remaining) : null;
    }

    private static void endOrdinaryAction(Entry entry, String reason) {
        var previous = entry.ordinaryAction;
        entry.ordinaryAction = null;
        CombatPresentationSync.transitionAction(entry.player, previous, null, reason);
    }

    private static boolean startRatedTimeStop(Entry entry, long now) {
        ServerPlayer player = entry.player;
        ParryEffects.RunningEffect effect = null;
        try {
            effect = TimeStopManager.startRated(player);
            if (effect == null) return false;
            if (!effect.isActive() || current(player) != entry || !entry.timeline.beginRatedTimeStop(now)) {
                TimeStopManager.abortEffect(effect);
                return false;
            }
            entry.effect = effect;
            failBasic(entry, "time_stop");
            return true;
        } catch (RuntimeException error) {
            if (effect != null) {
                try { TimeStopManager.abortEffect(effect); } catch (RuntimeException cleanup) { error.addSuppressed(cleanup); }
            }
            LOGGER.error("Rated time stop failed for {}", player.getUUID(), error);
            return false;
        }
    }

    private static boolean freshBasicInput(ServerPlayer player, ParryInputPayload input, long now) {
        if (!Float.isFinite(input.forwardInput()) || !Float.isFinite(input.leftInput())
                || Math.abs(input.forwardInput()) > 1 || Math.abs(input.leftInput()) > 1) return false;
        return ParryClockSync.ready(player) ? ParryClockSync.map(player, input.clockEpoch(), input.clientGameTick(), now,
                CombatConfig.PARRY_MAX_LATE_TICKS.get(), CombatConfig.PARRY_FUTURE_TOLERANCE.get()).isPresent()
                : input.clockEpoch() == 0 || input.clockEpoch() == ParryClockSync.epoch(player);
    }

    private static void stopActiveFromPress(Entry entry, long now) {
        if (entry.effect != null && stopEffect(entry)) {
            AttackWindup.beforeUse(entry.player);
            entry.timeline.effectEnded(now);
            OwnerPresentationReceipts.accepted(entry.player, "active_effect_cancel");
        }
    }

    private static boolean freshMicroInput(ServerPlayer player, ParryInputPayload input, long now) {
        if (ParryClockSync.ready(player)) {
            var mapped = ParryClockSync.map(player, input.clockEpoch(), input.clientGameTick(), now,
                    CombatConfig.PARRY_MAX_LATE_TICKS.get(), CombatConfig.PARRY_FUTURE_TOLERANCE.get());
            return mapped.isPresent() && ParryEligibilityHistory.eligibleAt(player, mapped.getAsLong());
        }
        // Exactly the existing unsynchronized epoch rule. No client timestamp grants retrospective immunity.
        return input.clockEpoch() == 0 || input.clockEpoch() == ParryClockSync.epoch(player);
    }

    private static void compensate(Entry entry, long inputTick, long now) {
        ServerPlayer player = entry.player;
        if (!ParryEligibilityHistory.eligibleAt(player, inputTick)) return;
        ParryDamageHistory.configure(CombatConfig.PARRY_HISTORY_TICKS.get(), CombatConfig.PARRY_HISTORY_CAPACITY.get());
        var ledger = ParryDamageHistory.ledger(player);
        var candidates = ledger.eligible(inputTick, now, entry.windowLast, CombatConfig.PARRY_MAX_LATE_TICKS.get());
        if (candidates.isEmpty()) return;
        // The first real eligible impact owns the attempt; never shop later hits for a better tier.
        var hit = candidates.getFirst();
        var context = hit.context();
        if (!context.qualifiedAtDamage() || !qualified(player)) return;
        var claim = ledger.reserve(hit);
        if (claim == null) return;
        var activation = entry.timeline.reserveAt(hit.tick(), now, hit.fall());
        if (activation == null) { ledger.abort(claim); return; }
        if (!activate(entry, activation, now)) { ledger.abort(claim); return; }
        if (!ledger.commit(claim)) {
            // Lifecycle changes inside a third-party provider invalidate its history reservation.
            if (stopEffect(entry)) entry.timeline.effectEnded(now);
            return;
        }
        if (!player.isAlive() || player.isRemoved()) return;
        float health = player.getHealth(), maximum = player.getMaxHealth();
        if (Float.isFinite(health) && Float.isFinite(maximum) && health > 0 && maximum > 0
                && Double.isFinite(hit.healthLoss()) && hit.healthLoss() > 0)
            player.setHealth((float) Math.min(maximum, (double) health + hit.healthLoss()));
        ParryDamageHistory.completeCompensation(player, context);
        if (context.kind() == ParryDamageRules.Kind.DIRECT)
            dev.combatprototype.rating.ServerRating.legacyDefense(player, context.source());
        stopParryMotion(player);
        stunRetreatAttacker(player, activation.outcome(), context.source());
        clearHarmfulEffects(player);
    }

    /** Commit only after a real provider starts, for both the live and historical path. */
    private static boolean activate(Entry entry, ParryTimeline.Activation activation, long now) {
        ServerPlayer player = entry.player;
        ParryEffects.RunningEffect effect = null;
        try {
            effect = ParryEffects.start(player, activation.outcome());
            if (effect == null || !effect.isActive() || !player.isAlive() || PLAYERS.get(player.getUUID()) != entry
                    || !entry.timeline.commit(activation, now, effect.execution() != null)) {
                if (effect != null) effect.stop();
                entry.timeline.abort(activation, now);
                return false;
            }
            entry.effect = effect;
            return true;
        } catch (RuntimeException error) {
            if (effect != null) {
                try { effect.stop(); } catch (RuntimeException cleanup) { error.addSuppressed(cleanup); }
            }
            entry.timeline.abort(activation, now);
            LOGGER.error("Parry effect failed for {}; original damage remains active", player.getUUID(), error);
            return false;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void basicIncoming(LivingIncomingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && ParryImpactGuard.claimIncoming(player, event.getSource())
                && interceptBasicDamage(player, event.getSource(), event.getAmount(), false)) event.setCanceled(true);
    }

    public static boolean interceptBasicForcedContact(ServerPlayer player, DamageSource source, float amount) {
        return interceptBasicDamage(player, source, amount, true);
    }

    private static boolean interceptBasicDamage(ServerPlayer player, DamageSource source, float amount, boolean forced) {
        var entry = current(player);
        if (entry == null || !player.server.isSameThread() || !BasicParryDamage.positive(amount)) return false;
        long now = clock(player);
        if (!entry.basic.window(now) || !basicEligible(player) || DefenseProtection.immuneTo(player, source)) return false;
        if (BasicParryDamage.eligible(player, source, amount, forced)) {
            var direct = source.getDirectEntity();
            Projectile projectile = direct instanceof Projectile candidate ? candidate : null;
            if (projectile == null || !entry.parriedProjectiles.containsKey(projectile)) {
                long contactId = PerfectCounterattack.nextActionId();
                var evidence = new BasicParryResolvedEvent.Hit(contactId, source.getEntity().getUUID(), direct.getUUID(),
                        VanillaThreats.currentContact(player, source));
                if (settleBasic(entry, now, contactId)) {
                    if (projectile != null) entry.parriedProjectiles.put(projectile, true);
                    ParryImpactGuard.mark(player, source, now);
                    CombatHitScope.onDefense(player, source);
                    publishBasic(entry, now, evidence);
                    return true;
                }
            }
        }
        if (!entry.basic.startup(now) || !phaseCovers(source)) return false;
        ParryImpactGuard.mark(player, source, now);
        CombatHitScope.onDefense(player, source);
        return true;
    }

    public static boolean interceptRedEyeControl(ServerPlayer player, LivingEntity attacker, UUID confrontation, ThreatEvent.Key contact) {
        var entry = current(player);
        if (entry == null || !player.server.isSameThread() || confrontation == null || contact == null) return false;
        long now = clock(player);
        if (!entry.basic.window(now) || !basicEligible(player) || !BasicParryDamage.hostile(player, attacker)) return false;
        var phase = ThreatEvents.ledger(player.server).event(contact).orElse(null);
        if (phase == null || phase.stage() != ThreatEvent.Stage.COMMITTED || phase.decisionTick() != now
                || phase.targetRelationship() != ThreatEvent.Relationship.HOSTILE || !player.getUUID().equals(phase.target())
                || !BasicParryResolvedEvent.RED_EYE_ADAPTER.equals(phase.source().adapter())
                || phase.source().dimension() != player.level().dimension() || !attacker.getUUID().equals(phase.source().attacker())
                || !attacker.getUUID().equals(phase.source().directEntity()) || phase.committedGeometry() == null
                || !phase.committedGeometry().intersects(player.getBoundingBox())) return false;
        return settleRedEye(entry, attacker, confrontation, contact, now);
    }

    public static boolean interceptRedEyeControl(RedEyeThreats.Contact contact) {
        ServerPlayer player = contact.player();
        var entry = current(player);
        if (entry == null || !player.server.isSameThread()) return false;
        long now = clock(player);
        var attacker = contact.core();
        if (now != contact.decisionTick() || !entry.basic.window(now) || !basicEligible(player)
                || !BasicParryDamage.hostile(player, attacker)) return false;
        return settleRedEye(entry, attacker, contact.confrontation(), contact.key(), now);
    }

    private static boolean settleRedEye(Entry entry, LivingEntity attacker, UUID confrontation, ThreatEvent.Key contact, long now) {
        if (entry.redEyeDecisionTick != now) {
            entry.redEyeDecisionTick = now;
            entry.parriedRedEye.clear();
        }
        if (entry.parriedRedEye.contains(contact.attackId()) || !settleBasic(entry, now, PerfectCounterattack.nextActionId())) return false;
        entry.parriedRedEye.add(contact.attackId());
        publishBasic(entry, now, new BasicParryResolvedEvent.RedEyeControl(contact, attacker.getUUID(), confrontation));
        return true;
    }

    private static boolean settleBasic(Entry entry, long now, long sequence) {
        var result = ServerRating.basicParry(entry.player, sequence, entry.basicReceipt);
        if (result == null || result.outcome() != RatingLedger.Outcome.ACCEPTED || !entry.basic.succeed(now)) return false;
        entry.basicReceipt = null;
        var guard = entry.basicAction;
        entry.basicAction = new ActionPhase(entry.basicToken, "ux03_basic_parry", "confirm", now,
                now + Math.min(BASIC_CONFIRM_POSE_TICKS, entry.basic.phaseRemaining(now)));
        CombatPresentationSync.transitionAction(entry.player, guard, entry.basicAction, "confirmed");
        CombatDiagnostics.log("basic parry succeeded player={} token={} tick={} sequence={} delta={} score={}",
                entry.player.getUUID(), entry.basicToken, now, sequence, result.delta(), result.balance());
        return true;
    }

    private static void publishBasic(Entry entry, long now, BasicParryResolvedEvent.Evidence evidence) {
        sync(entry);
        var event = new BasicParryResolvedEvent(entry.player, now, evidence);
        long instanceId = entry.basicToken;
        NeoForge.EVENT_BUS.post(event);
        publishBasicFeedback(event, instanceId);
    }

    private static void publishBasicFeedback(BasicParryResolvedEvent event, long instanceId) {
        var player = event.player();
        CombatPresentationSync.sendOwner(player, subject -> {
            if (event.evidence() instanceof BasicParryResolvedEvent.Hit hit) {
                var attacker = player.serverLevel().getEntity(hit.attacker());
                return new CombatPresentationPayload.Feedback(subject, instanceId, -1, "basic_parry_hit",
                        attacker == null ? -1 : attacker.getId());
            }
            var control = (BasicParryResolvedEvent.RedEyeControl) event.evidence();
            var attacker = player.serverLevel().getEntity(control.originalAttacker());
            return new CombatPresentationPayload.Feedback(subject, instanceId, -1, "basic_parry_control",
                    attacker == null ? -1 : attacker.getId());
        });
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void damage(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level().isClientSide
                || !Float.isFinite(event.getNewDamage()) || event.getNewDamage() <= 0) return;
        if (!dev.combatprototype.attack.CombatHitScope.compound(player, event.getSource()) && interceptLive(player, event.getSource())) {
            dev.combatprototype.attack.CombatHitScope.onDefense(player, event.getSource());
            event.setNewDamage(0);
        }
    }

    /** Called before either component of a compound hit, or at the original live damage gate. */
    public static boolean interceptLive(ServerPlayer player, DamageSource source) {
        if (interceptCounter(player, source)) return true;
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || entry.dimension != player.level().dimension()) return false;
        if (!qualified(player)) {
            if (entry.timeline.state() == ParryTimeline.State.WINDOW) { entry.timeline.clear(); sync(entry); }
            return false;
        }
        var kind = ParryDamageRules.classify(player, source);
        if (kind == ParryDamageRules.Kind.EXCLUDED) return false;
        long now = clock(player);
        var activation = entry.timeline.reserve(now, kind == ParryDamageRules.Kind.FALL);
        if (activation == null) return false;
        if (!activate(entry, activation, now)) return false;
        if (kind == ParryDamageRules.Kind.DIRECT)
            dev.combatprototype.rating.ServerRating.legacyDefense(player, source);
        // This transaction owns only this damage attempt. It never installs placeholder invulnerability.
        stopParryMotion(player);
        ParryImpactGuard.mark(player, source, now);
        stunRetreatAttacker(player, activation.outcome(), source);
        clearHarmfulEffects(player);
        if (entry.ordinaryAction != null && entry.ordinaryAction.instanceId() == activation.token())
            endOrdinaryAction(entry, "confirmed");
        sync(entry);
        return true;
    }

    /** Same damage classification and impact guard as an ordinary live parry. Forced health loss
     * calls this only after its own permission/immunity/positive-damage checks. No historical claims. */
    public static boolean interceptCounter(ServerPlayer player, DamageSource source) {
        if (!CombatHitIdentity.canCounter(player, source) || !EntityFreezeManager.isFrozen(player) || ParryDamageRules.classify(player, source) != ParryDamageRules.Kind.DIRECT) return false;
        long now = clock(player);
        if (!TimeStopManager.tryCounterHit(player, source, now)) return false;
        stopParryMotion(player);
        ParryImpactGuard.mark(player, source, now);
        clearHarmfulEffects(player);
        return true;
    }

    private static void stopParryMotion(ServerPlayer player) {
        player.setDeltaMovement(Vec3.ZERO);
        player.hasImpulse = true;
        player.hurtMarked = true;
        if (player.connection != null) player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(player));
    }

    private static void stunRetreatAttacker(ServerPlayer player, ParryOutcome outcome, net.minecraft.world.damagesource.DamageSource source) {
        if (outcome != ParryOutcome.DODGE || source == null) return;
        var trigger = source.getEntity() != null ? source.getEntity() : source.getDirectEntity();
        if (trigger instanceof net.minecraft.world.entity.LivingEntity attacker && attacker != player
                && attacker.isAlive() && !attacker.isRemoved() && attacker.level() == player.level())
            StunManager.stun(attacker, 10);
    }

    private static void clearHarmfulEffects(ServerPlayer player) {
        for (var effect : new ArrayList<>(player.getActiveEffects())) {
            if (effect.getEffect().value().getCategory() != MobEffectCategory.HARMFUL) continue;
            // Requirement clears all harmful effects. Retain attributes/client cleanup while avoiding a removal veto.
            var removed = player.removeEffectNoUpdate(effect.getEffect());
            if (removed != null) ((LivingEffectRemovalAccess) player).combatprototype$effectRemoved(removed);
        }
        player.clearFire();
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void knockback(LivingKnockBackEvent event) {
        if (ParryImpactGuard.suppressKnockback(event.getEntity())) event.setCanceled(true);
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void explosion(ExplosionKnockbackEvent event) {
        if (!(event.getAffectedEntity() instanceof ServerPlayer player)) return;
        if (ParryImpactGuard.suppressExplosion(player, event.getExplosion(), clock(player))) event.setKnockbackVelocity(Vec3.ZERO);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        if ((now & 127L) == 0) CounterStopCooldowns.get(event.getServer()).prune(now, CombatConfig.PARRY_MAX_LATE_TICKS.get());
        ParryImpactGuard.cleanup(now);
        DISCONNECTED_COOLDOWNS.values().removeIf(saved -> saved.readyAt() <= now && saved.basicReadyAt() <= now);
        for (Entry entry : new ArrayList<>(PLAYERS.values())) {
            ServerPlayer player = entry.player;
            if (!player.isAlive() || player.isRemoved() || player.isSpectator() || entry.dimension != player.level().dimension()) {
                stopAndClear(entry); sync(entry); continue;
            }
            if (entry.timeline.state() == ParryTimeline.State.WINDOW && !qualified(player)) entry.timeline.clear();
            advanceBasic(entry, now);
            if (entry.effect != null) {
                try {
                    if (!entry.effect.isActive()) { entry.effect = null; entry.timeline.effectEnded(now); }
                } catch (RuntimeException error) {
                    LOGGER.error("Parry effect status failed for {}", player.getUUID(), error);
                    if (stopEffect(entry, true)) entry.timeline.effectEnded(now);
                }
            }
            entry.timeline.pauseCooldown(now, TimeStopManager.pausesParry(player));
            if ((now & 3L) == 0 || wireState(entry) != entry.syncedState) sync(entry);
        }
    }
    private static byte wireState(Entry entry) {
        long now = clock(entry.player);
        if (entry.basic.phased(now) || EvasiveEffects.isPerfectPhased(entry.player)) return ParryStatePayload.EFFECT;
        if (entry.basic.window(now)) return ParryStatePayload.WINDOW;
        if (entry.timeline.state() != ParryTimeline.State.ACTIVE && entry.basic.cooldownRemaining(now) > 0)
            return ParryStatePayload.COOLDOWN;
        return switch (entry.timeline.state()) {
            case IDLE -> ordinaryPenalty(entry.player, clock(entry.player)) > 0 ? ParryStatePayload.COOLDOWN : ParryStatePayload.IDLE;
            case WINDOW, ACTIVATING -> ParryStatePayload.WINDOW;
            case ACTIVE -> ParryStatePayload.EFFECT;
            case COOLDOWN -> ParryStatePayload.COOLDOWN;
        };
    }
    static void syncBStep(ServerPlayer player) {
        var entry = current(player);
        if (entry != null) sync(entry);
    }

    static void perfectPhaseChanged(ServerPlayer player) {
        var entry = current(player);
        if (entry != null) sync(entry);
    }

    static void syncEmergency(ServerPlayer player) { sync(entry(player)); }

    private static void sync(Entry entry) {
        var ordinary = entry.ordinaryAction;
        if (ordinary != null && entry.timeline.state() != ParryTimeline.State.ACTIVATING) {
            long now = clock(entry.player);
            if (entry.timeline.windowRemaining(ordinary.instanceId(), now) == 0)
                endOrdinaryAction(entry, now >= ordinary.endTickExclusive() ? "expired" : "interrupted");
        }
        ParryEligibilityHistory.observe(entry.player);
        byte state = wireState(entry);
        int remaining = switch (entry.timeline.state()) {
            case WINDOW, ACTIVATING -> Math.max(0, entry.windowLast - entry.timeline.windowElapsed(clock(entry.player)));
            case COOLDOWN, IDLE -> Math.max(entry.timeline.cooldownRemaining(clock(entry.player)), ordinaryPenalty(entry.player, clock(entry.player)));
            case ACTIVE -> entry.effect == null ? 0 : Math.max(0, entry.effect.remainingTicks());
            default -> 0;
        };
        byte outcome = entry.timeline.activeOutcome() == null ? ParryStatePayload.NONE : switch (entry.timeline.activeOutcome()) {
            case TIME_STOP -> ParryStatePayload.TIME_STOP;
            case PHASE -> ParryStatePayload.PHASE;
            case DODGE -> ParryStatePayload.DODGE;
        };
        long now = clock(entry.player);
        int perfectRemaining = EvasiveEffects.perfectPhaseRemaining(entry.player);
        if (perfectRemaining > 0) {
            outcome = ParryStatePayload.PHASE;
            remaining = perfectRemaining;
        } else if (entry.basic.phased(now)) {
            outcome = ParryStatePayload.ORDINARY_PHASE;
            remaining = entry.basic.phaseRemaining(now);
        } else if (entry.basic.window(now)) remaining = entry.basic.windowRemaining(now);
        else if (state == ParryStatePayload.COOLDOWN) remaining = Math.max(remaining, entry.basic.cooldownRemaining(now));
        int emergencyRemaining = TimeStopManager.emergencyRemaining(entry.player);
        if (emergencyRemaining > 0) {
            state = ParryStatePayload.EFFECT;
            outcome = ParryStatePayload.TIME_STOP;
            remaining = emergencyRemaining;
        }
        if (entry.player.connection != null)
            PacketDistributor.sendToPlayer(entry.player, new ParryStatePayload(entry.timeline.lastToken(), entry.player.level().dimension().location(), state, outcome, remaining,
                    Math.max(BStepManager.cooldownRemaining(entry.player), MicroDodgeManager.cooldownRemaining(entry.player)),
                    Math.max(BStepManager.protectionRemaining(entry.player), MicroDodgeManager.protectionRemaining(entry.player))));
        entry.syncedState = state;
        syncCounter(entry.player);
    }
    private static void syncCounter(ServerPlayer player) {
        if (player.connection == null || player.connection.getConnection().channel() == null
                || !player.connection.hasChannel(CounterStopStatePayload.TYPE)) return;
        var result = TimeStopManager.counterFeedback(player, clock(player));
        PacketDistributor.sendToPlayer(player, new CounterStopStatePayload(player.level().dimension().location(),
                result.stage(), result.windowTicks(), counterCooldownRemaining(player), TimeStopManager.pausesParry(player)));
    }
    private static boolean stopEffect(Entry entry) { return stopEffect(entry, false); }

    private static boolean stopEffect(Entry entry, boolean abort) {
        var effect = entry.effect;
        if (effect == null) return true;
        try {
            if (abort) TimeStopManager.abortEffect(effect);
            else effect.stop();
            if (effect.isActive()) return false;
            entry.effect = null;
            return true;
        } catch (RuntimeException error) {
            LOGGER.error("Parry effect cleanup failed for {}; success cooldown has not started", entry.player.getUUID(), error);
            return false;
        }
    }
    private static void stopAndClear(Entry entry) {
        long now = clock(entry.player);
        entry.timeline.advance(now);
        EvasiveEffects.cancelPerfectPhase(entry.player);
        stopEffect(entry, true);
        entry.effect = null;
        entry.timeline.effectEnded(now);
        entry.timeline.clear();
        endOrdinaryAction(entry, "session_end");
        failBasic(entry, "session_end");
        endOrdinaryPhase(entry, now, "session_end");
        if (entry.basicAction != null) endBasicAction(entry, "session_end");
        ParryImpactGuard.clear(entry.player);
    }
    public static void cancel(ServerPlayer player) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry != null && entry.player == player) { entry.timeline.advance(clock(player)); stopAndClear(entry); sync(entry); }
    }
    @SubscribeEvent public static void teleport(EntityTeleportEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !EvasiveEffects.isInternalMovement(player) && !dev.combatprototype.finisher.FinisherManager.isInternalMovement(player)) cancel(player);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { if (event.getEntity() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) { if (event.getEntity() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone event) { if (event.getOriginal() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sync(entry(player));
        }
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        Entry entry = PLAYERS.get(event.getEntity().getUUID());
        if (entry != null && entry.player == event.getEntity()) {
            stopAndClear(entry);
            PLAYERS.remove(entry.player.getUUID(), entry);
            long now = clock(entry.player);
            int remaining = entry.timeline.cooldownRemaining(now);
            int basicRemaining = entry.basic.cooldownRemaining(now);
            if (remaining > 0 || basicRemaining > 0) DISCONNECTED_COOLDOWNS.put(entry.player.getUUID(),
                    new DisconnectedCooldown(now + remaining, now + entry.timeline.refundableRemaining(now), now + basicRemaining));
        }
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        for (Entry entry : PLAYERS.values()) stopAndClear(entry);
        PLAYERS.clear(); DISCONNECTED_COOLDOWNS.clear(); ParryImpactGuard.clearAll();
    }
    private ParryManager() {}
}
