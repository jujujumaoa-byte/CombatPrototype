package dev.combatprototype.defense;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.mixin.LivingEffectRemovalAccess;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.network.ParryStatePayload;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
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
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<UUID, Entry> PLAYERS = new HashMap<>();
    private static final Map<UUID, Long> DISCONNECTED_COOLDOWNS = new HashMap<>();
    private static final class Entry {
        ServerPlayer player;
        ResourceKey<Level> dimension;
        final ParryTimeline timeline;
        final int windowLast;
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
    public static void attackExecuted(ServerPlayer player) {
        Entry entry = entry(player);
        if (entry.timeline.extendCooldown(clock(player), 20)) sync(entry);
    }
    static boolean clearCooldownForPerfectDodge(ServerPlayer player) {
        Entry entry = entry(player);
        boolean cleared = entry.timeline.clearCooldown(clock(player));
        if (cleared) sync(entry);
        return cleared;
    }
    public static boolean derivedStarted(ServerPlayer player, UUID source) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || entry.dimension != player.level().dimension()
                || entry.effect == null || source == null || !source.equals(entry.effect.sourceId())
                || !entry.effect.isActive()) return false;
        return entry.timeline.markDerived(entry.timeline.activeActivation(), clock(player));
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
            Long deadline = DISCONNECTED_COOLDOWNS.remove(id);
            long now = clock(player);
            if (deadline != null && deadline > now) created.timeline.extendCooldown(now, (int) (deadline - now));
            return created;
        });
        if (entry.player != player || entry.dimension != player.level().dimension()) {
            stopAndClear(entry);
            entry.player = player; entry.dimension = player.level().dimension();
        }
        return entry;
    }
    private static boolean qualified(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !StunManager.isStunned(player) && !CombatStatus.blocksActions(player)
                && player.containerMenu == player.inventoryMenu && WeaponClassifier.classify(player.getMainHandItem()) != ChargeKind.NONE;
    }
    public static boolean eligibleForParry(ServerPlayer player) { return qualified(player); }
    /** A different use-key route still gives an already running time stop or phase its cancellation. */
    static boolean cancelOwnedEffectForUse(ServerPlayer player) {
        if (!TimeStopManager.isOwnerActive(player) && !EvasiveEffects.isPhased(player)) return false;
        Entry current = PLAYERS.get(player.getUUID());
        if (current != null && current.player == player && current.effect != null) {
            if (stopEffect(current)) current.timeline.effectEnded(clock(player));
            sync(current);
        }
        return true;
    }
    public static void handle(ServerPlayer player, ParryInputPayload input) {
        if (input.token() <= 0 || input.clientGameTick() < 0 || input.action() < ParryInputPayload.PRESS || input.action() > ParryInputPayload.COOLDOWN_PRESS) return;
        Entry entry = entry(player);
        long now = clock(player);
        entry.timeline.advance(now);
        if (input.action() == ParryInputPayload.CANCEL) {
            if (input.token() == entry.timeline.lastToken() && entry.timeline.state() == ParryTimeline.State.WINDOW) entry.timeline.clear();
            sync(entry); return;
        }
        if (input.token() <= entry.timeline.lastToken()) return;
        if (!AttackWindup.beforeUse(player)) {
            entry.timeline.consumePress(input.token(), now);
            sync(entry);
            return;
        }
        // Active cancellation owns this press before timestamp mapping or equipment eligibility.
        if (entry.timeline.state() == ParryTimeline.State.ACTIVE) {
            var result = entry.timeline.press(input.token(), now);
            if (result == ParryTimeline.PressResult.CANCEL_REQUESTED && entry.effect != null && stopEffect(entry))
                entry.timeline.effectEnded(now);
            sync(entry); return;
        }
        ChargeManager.cancel(player);
        ParryEligibilityHistory.observe(player);
        if (entry.timeline.state() == ParryTimeline.State.COOLDOWN || input.action() == ParryInputPayload.COOLDOWN_PRESS) {
            // One shared token owns exactly one route. Consume even a refused/blocked/expired dodge;
            // it cannot be replayed after expiry or a perfect-dodge reset.
            if (entry.timeline.consumePress(input.token(), now) && freshMicroInput(player, input, now))
                MicroDodgeManager.tryStart(player, input.token(), input.forwardInput(), input.leftInput());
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
        ParryTimeline.PressResult result = entry.timeline.pressAt(input.token(), inputTick, now);
        if (result == ParryTimeline.PressResult.CANCEL_REQUESTED) {
            if (entry.effect != null) {
                if (stopEffect(entry)) entry.timeline.effectEnded(now);
            }
            sync(entry); return;
        }
        if (!qualified(player) && entry.timeline.state() == ParryTimeline.State.WINDOW) entry.timeline.clear();
        else if (measured && result == ParryTimeline.PressResult.OPENED) compensate(entry, inputTick, now);
        entry.timeline.advance(now);
        sync(entry);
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
        clearHarmfulEffects(player);
    }

    /** Commit only after a real provider starts, for both the live and historical path. */
    private static boolean activate(Entry entry, ParryTimeline.Activation activation, long now) {
        ServerPlayer player = entry.player;
        ParryEffects.RunningEffect effect = null;
        try {
            effect = ParryEffects.start(player, activation.outcome());
            if (effect == null || !effect.isActive() || !player.isAlive() || PLAYERS.get(player.getUUID()) != entry
                    || !entry.timeline.commit(activation, now)) {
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
    public static void damage(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level().isClientSide
                || !Float.isFinite(event.getNewDamage()) || event.getNewDamage() <= 0) return;
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || entry.dimension != player.level().dimension()) return;
        if (!qualified(player)) {
            if (entry.timeline.state() == ParryTimeline.State.WINDOW) { entry.timeline.clear(); sync(entry); }
            return;
        }
        var kind = ParryDamageRules.classify(player, event.getSource());
        if (kind == ParryDamageRules.Kind.EXCLUDED) return;
        long now = clock(player);
        var activation = entry.timeline.reserve(now, kind == ParryDamageRules.Kind.FALL);
        if (activation == null) return;
        if (!activate(entry, activation, now)) return;
        // This transaction owns only this damage attempt. It never installs placeholder invulnerability.
        event.setNewDamage(0);
        ParryImpactGuard.mark(player, event.getSource(), now);
        clearHarmfulEffects(player);
        sync(entry);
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
        ParryImpactGuard.cleanup(now);
        DISCONNECTED_COOLDOWNS.values().removeIf(deadline -> deadline <= now);
        for (Entry entry : new ArrayList<>(PLAYERS.values())) {
            ServerPlayer player = entry.player;
            if (!player.isAlive() || player.isRemoved() || player.isSpectator() || entry.dimension != player.level().dimension()) {
                stopAndClear(entry); sync(entry); continue;
            }
            if (entry.timeline.state() == ParryTimeline.State.WINDOW && !qualified(player)) entry.timeline.clear();
            if (entry.effect != null) {
                try {
                    if (!entry.effect.isActive()) { entry.effect = null; entry.timeline.effectEnded(now); }
                } catch (RuntimeException error) {
                    LOGGER.error("Parry effect status failed for {}", player.getUUID(), error);
                    if (stopEffect(entry)) entry.timeline.effectEnded(now);
                }
            }
            entry.timeline.advance(now);
            if ((now & 3L) == 0 || wireState(entry) != entry.syncedState) sync(entry);
        }
    }
    private static byte wireState(Entry entry) {
        return switch (entry.timeline.state()) {
            case IDLE -> ParryStatePayload.IDLE;
            case WINDOW, ACTIVATING -> ParryStatePayload.WINDOW;
            case ACTIVE -> ParryStatePayload.EFFECT;
            case COOLDOWN -> ParryStatePayload.COOLDOWN;
        };
    }
    private static void sync(Entry entry) {
        ParryEligibilityHistory.observe(entry.player);
        byte state = wireState(entry);
        int remaining = switch (entry.timeline.state()) {
            case WINDOW, ACTIVATING -> Math.max(0, entry.windowLast - entry.timeline.windowElapsed(clock(entry.player)));
            case COOLDOWN -> entry.timeline.cooldownRemaining(clock(entry.player));
            case ACTIVE -> entry.effect == null ? 0 : Math.max(0, entry.effect.remainingTicks());
            default -> 0;
        };
        byte outcome = entry.timeline.activeOutcome() == null ? ParryStatePayload.NONE : switch (entry.timeline.activeOutcome()) {
            case TIME_STOP -> ParryStatePayload.TIME_STOP;
            case PHASE -> ParryStatePayload.PHASE;
            case DODGE -> ParryStatePayload.DODGE;
        };
        PacketDistributor.sendToPlayer(entry.player, new ParryStatePayload(entry.timeline.lastToken(), entry.player.level().dimension().location(), state, outcome, remaining,
                MicroDodgeManager.cooldownRemaining(entry.player), MicroDodgeManager.protectionRemaining(entry.player)));
        entry.syncedState = state;
    }
    private static boolean stopEffect(Entry entry) {
        var effect = entry.effect;
        if (effect == null) return true;
        try {
            effect.stop();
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
        stopEffect(entry);
        entry.effect = null;
        entry.timeline.effectEnded(now);
        entry.timeline.clear();
        ParryImpactGuard.clear(entry.player);
    }
    public static void cancel(ServerPlayer player) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry != null && entry.player == player) { entry.timeline.advance(clock(player)); stopAndClear(entry); sync(entry); }
    }
    @SubscribeEvent public static void death(LivingDeathEvent event) { if (event.getEntity() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void teleport(EntityTeleportEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !EvasiveEffects.isInternalMovement(player) && !dev.combatprototype.finisher.FinisherManager.isInternalMovement(player)) cancel(player);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { if (event.getEntity() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) { if (event.getEntity() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone event) { if (event.getOriginal() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && DISCONNECTED_COOLDOWNS.containsKey(player.getUUID()))
            sync(entry(player));
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        Entry entry = PLAYERS.get(event.getEntity().getUUID());
        if (entry != null && entry.player == event.getEntity()) {
            stopAndClear(entry);
            PLAYERS.remove(entry.player.getUUID(), entry);
            long now = clock(entry.player);
            int remaining = entry.timeline.cooldownRemaining(now);
            if (remaining > 0) DISCONNECTED_COOLDOWNS.put(entry.player.getUUID(), now + remaining);
        }
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        for (Entry entry : PLAYERS.values()) stopAndClear(entry);
        PLAYERS.clear(); DISCONNECTED_COOLDOWNS.clear(); ParryImpactGuard.clearAll();
    }
    private ParryManager() {}
}
