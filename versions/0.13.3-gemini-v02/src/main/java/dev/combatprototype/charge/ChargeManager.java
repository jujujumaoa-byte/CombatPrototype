package dev.combatprototype.charge;

import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.defense.TimeStopSwordTap;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.CombatDiagnostics;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.attack.BlackFlashWindow;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.ParryDamageRules;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ChargeStatePayload;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.state.ChargeProgress;
import dev.combatprototype.state.ChargeSession;
import dev.combatprototype.crossbow.CrossbowLock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Server-authoritative charge state. Every mutation runs on the server's main thread. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class ChargeManager {
    private static final Map<UUID, ActiveCharge> ACTIVE = new HashMap<>();
    private static final Map<UUID, SwordTap> SWORD_TAPS = new HashMap<>();
    // Kept after release/cancel to reject a replayed START; removed only at disconnect/server stop.
    private static final Map<UUID, Long> LAST_TOKENS = new HashMap<>();
    private static final long HEARTBEAT_TIMEOUT_TICKS = 60;

    private record SwordTap(ServerPlayer player, long token, int slot, ItemStack weapon, ResourceKey<Level> dimension) {
        SwordTap(ServerPlayer player, long token) {
            this(player, token, player.getInventory().selected, player.getMainHandItem().copy(), player.level().dimension());
        }
        boolean eligible(ServerPlayer current) {
            return current == player && validInputActor(current) && dimension.equals(current.level().dimension())
                    && current.getInventory().selected == slot
                    && WeaponClassifier.classify(current.getMainHandItem()) == ChargeKind.SWORD
                    && ItemStack.isSameItemSameComponents(weapon, current.getMainHandItem());
        }
    }

    private static final class ActiveCharge {
        final ServerPlayer player;
        final ChargeSession session;
        final int slot;
        final ItemStack weapon;
        final ResourceKey<Level> dimension;
        final boolean crouchTapOnly;
        final ChargeProgress progress;
        CrossbowLock crossbow;
        long lastHeartbeat;

        ActiveCharge(ServerPlayer player, ChargeSession session) {
            this.player = player;
            this.session = session;
            slot = player.getInventory().selected;
            weapon = player.getMainHandItem().copy();
            dimension = player.level().dimension();
            lastHeartbeat = session.startedTick();
            crouchTapOnly = session.kind() == ChargeKind.PUNCH && player.isShiftKeyDown();
            progress = session.kind() == ChargeKind.CROSSBOW ? null
                    : new ChargeProgress(threshold(session.kind()), session.startedTick());
            if (session.kind() == ChargeKind.CROSSBOW) crossbow = new CrossbowLock(player, session.token());
        }
    }

    public static int threshold(ChargeKind kind) {
        return switch (kind) {
            case PUNCH -> CombatConfig.PUNCH_CHARGE_TICKS.get();
            case SWORD -> CombatConfig.SWORD_CHARGE_TICKS.get();
            case CROSSBOW -> CombatConfig.CROSSBOW_CHARGE_TICKS.get();
            case NONE -> 0;
        };
    }

    public static boolean isCharging(Player player) {
        return ACTIVE.containsKey(player.getUUID());
    }

    public static void handle(ServerPlayer player, ChargeInputPayload input) {
        handle(player, input, System.nanoTime());
    }

    public static void handle(ServerPlayer player, ChargeInputPayload input, long receivedNanos) {
        if (input.token() <= 0 || input.action() < ChargeInputPayload.START || input.action() > ChargeInputPayload.SWORD_TAP_START) return;
        if (input.action() == ChargeInputPayload.RELEASE || input.action() == ChargeInputPayload.CANCEL)
            SusanooManager.chargeRelease(player, input.token());
        if (input.action() == ChargeInputPayload.CANCEL) {
            TimeStopSwordTap.cancel(player, input.token());
            AttackWindup.cancelPress(player, input.token());
        }
        if (input.action() != ChargeInputPayload.KEEP_ALIVE) CombatDiagnostics.log(
                "server charge input player={} action={} token={} target={} yaw={} pitch={} hand={}",
                player.getUUID(), input.action(), input.token(), input.targetId(), player.getYRot(), player.getXRot(), player.getMainHandItem());
        if (input.action() == ChargeInputPayload.START || input.action() == ChargeInputPayload.SWORD_TAP_START) {
            start(player, input.token(), input.action() == ChargeInputPayload.SWORD_TAP_START, receivedNanos);
            return;
        }
        SwordTap tap = SWORD_TAPS.get(player.getUUID());
        if (tap != null && tap.token() == input.token()) {
            if (input.action() == ChargeInputPayload.RELEASE || input.action() == ChargeInputPayload.CANCEL) {
                SWORD_TAPS.remove(player.getUUID(), tap);
                sendInactive(player, tap.token());
                if (input.action() == ChargeInputPayload.RELEASE && tap.eligible(player)) {
                    if (!TimeStopSwordTap.buffer(player, input.token(), input.targetId(), receivedNanos))
                        AttackWindup.ordinary(player, input.token(), input.targetId());
                }
            }
            return;
        }
        ActiveCharge charge = ACTIVE.get(player.getUUID());
        if (charge == null || charge.session.token() != input.token()) {
            if (input.action() == ChargeInputPayload.CANCEL) TimeStopGrabManager.cancelPending(player, input.token());
            return;
        }
        switch (input.action()) {
            case ChargeInputPayload.RELEASE -> release(player, charge, input.targetId(), receivedNanos);
            case ChargeInputPayload.CANCEL -> { TimeStopGrabManager.cancelPending(player); clearCharge(player, "client_cancel"); }
            case ChargeInputPayload.KEEP_ALIVE -> charge.lastHeartbeat = player.level().getGameTime();
            default -> { }
        }
    }

    private static boolean validInputActor(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !StunManager.isStunned(player)
                && !CombatStatus.blocksActions(player) && player.containerMenu == player.inventoryMenu;
    }

    private static void start(ServerPlayer player, long token, boolean tapRequested, long receivedNanos) {
        if (token <= LAST_TOKENS.getOrDefault(player.getUUID(), 0L)) {
            CombatDiagnostics.log("server rejected replay player={} token={}", player.getUUID(), token); return;
        }
        LAST_TOKENS.put(player.getUUID(), token);
        if (AttackWindup.pending(player) || TimeStopGrabManager.waitingForRelease(player) || TimeStopSwordTap.waitingForRelease(player)) {
            sendInactive(player, token);
            return;
        }
        clearCharge(player, "replaced_by_start");
        ChargeKind kind = WeaponClassifier.classifyCharge(player);
        if (kind == ChargeKind.SWORD && validInputActor(player)
                && (TimeStopSwordTap.press(player, token, receivedNanos) || AttackWindup.pending(player))) {
            sendInactive(player, token);
            return;
        }
        if (tapRequested || kind == ChargeKind.SWORD && SlashCooldown.remaining(player) > 0) {
            TimeStopGrabManager.cancelPending(player);
            // This latch owns only the ordinary release. It never accumulates charge or applies a speed modifier.
            if (kind == ChargeKind.SWORD && validInputActor(player)) {
                SWORD_TAPS.put(player.getUUID(), new SwordTap(player, token));
                PacketDistributor.sendToPlayer(player, new ChargeStatePayload(token, ChargeKind.NONE.ordinal(), 0, 0, true));
            } else sendInactive(player, token);
            return;
        }
        CombatDiagnostics.log("start player={} token={} kind={} posture={} stunned={} blocked={} menu={}", player.getUUID(), token, kind,
                player.getPose(), StunManager.isStunned(player), CombatStatus.blocksActions(player), player.containerMenu == player.inventoryMenu);
        boolean crouchEntityTap = kind == ChargeKind.PUNCH && player.isShiftKeyDown()
                && dev.combatprototype.attack.PunchHandler.targetOnRay(player, player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE), e -> true) != null;
        if (kind == ChargeKind.NONE || (kind == ChargeKind.PUNCH && player.isShiftKeyDown() && !crouchEntityTap)
                || !validInputActor(player) || !ChargeControl.prepare(player)) {
            TimeStopGrabManager.cancelPending(player);
            sendInactive(player, token);
            return;
        }
        if (TimeStopGrabManager.onAttackPress(player, token, receivedNanos) || AttackWindup.pending(player)) {
            sendInactive(player, token); return;
        }
        ActiveCharge charge = new ActiveCharge(player, new ChargeSession(token, kind, player.level().getGameTime()));
        ACTIVE.put(player.getUUID(), charge);
        ChargeControl.applySpeed(player, kind);
        sync(player, charge);
    }

    private static boolean stillEligible(ServerPlayer player, ActiveCharge charge) {
        return eligibilityFailure(player, charge) == null;
    }

    private static String eligibilityFailure(ServerPlayer player, ActiveCharge charge) {
        if (charge.player != player) return "player_instance_changed";
        if (!ChargeControl.validPosture(player)) return "invalid_posture_or_lifecycle";
        if (StunManager.isStunned(player)) return "stunned";
        if (CombatStatus.blocksActions(player)) return "action_blocked";
        if (player.containerMenu != player.inventoryMenu) return "menu_open";
        if (!player.level().dimension().equals(charge.dimension)) return "dimension_changed";
        if (player.getInventory().selected != charge.slot) return "slot_changed";
        if (!ItemStack.isSameItemSameComponents(charge.weapon, player.getMainHandItem())) return "weapon_components_changed";
        if (WeaponClassifier.classifyCharge(player) != charge.session.kind()) return "weapon_kind_changed";
        if (charge.session.kind() == ChargeKind.SWORD && SlashCooldown.remaining(player) > 0) return "slash_cooldown";
        return null;
    }

    private static void release(ServerPlayer player, ActiveCharge charge, int targetId, long receivedNanos) {
        String failure = eligibilityFailure(player, charge);
        boolean eligible = failure == null;
        long now = player.level().getGameTime();
        int chargedTicks = progress(charge, now);
        if (charge.crossbow != null) {
            CrossbowLock crossbow = charge.crossbow;
            if (eligible) crossbow.advance(chargedTicks); // Include the exact 100-tick release opportunity.
            if (ACTIVE.get(player.getUUID()) != charge) return; // A lock hook may cancel/replace this press.
            charge.crossbow = null;
            clearCharge(player, eligible ? "crossbow_release" : "crossbow_rejected:" + failure);
            if (eligible) crossbow.release(); else crossbow.cancel();
            return;
        }
        boolean blackFlash = charge.session.kind() == ChargeKind.PUNCH && !charge.crouchTapOnly && CombatConfig.BLACK_FLASH_ENABLED.get()
                && BlackFlashWindow.contains(charge.progress.fullAt(), now, CombatConfig.BLACK_FLASH_WINDOW.get());
        boolean full = charge.progress.full() && !charge.crouchTapOnly;
        CombatDiagnostics.log("release player={} token={} kind={} elapsed={} required={} eligible={} full={} requestedTarget={}",
                player.getUUID(), charge.session.token(), charge.session.kind(), chargedTicks, charge.progress.required(), eligible, full, targetId);
        // Consume before invoking attack/event code. Reentrant callbacks and repeated RELEASE cannot fire twice.
        clearCharge(player, eligible ? "release_consumed" : "release_rejected:" + failure);
        if (!eligible) { TimeStopGrabManager.cancelPending(player); return; }
        if (full) {
            TimeStopGrabManager.cancelPending(player);
            TimeStopSwordTap.cancel(player);
            var release = new ChargedAttackReleasedEvent(player, charge.session.kind(), chargedTicks, charge.session.token(), blackFlash);
            AttackWindup.charged(release);
            return;
        }
        if (TimeStopGrabManager.deferShortRelease(player, charge.session.token(), targetId, receivedNanos)) return;
        if (charge.session.kind() == ChargeKind.SWORD && TimeStopSwordTap.buffer(player, charge.session.token(), targetId, receivedNanos)) return;
        AttackWindup.ordinary(player, charge.session.token(), targetId);
    }

    /** Executes a committed ordinary attack through the authoritative target gate. */
    public static void ordinaryAttack(ServerPlayer player, int targetId) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator() || StunManager.isStunned(player) || CombatStatus.blocksActions(player)) return;
        Entity target = player.level().getEntity(targetId);
        // Native non-living interactions (boats, frames, deflectable projectiles) keep their existing aim gate.
        if(validOrdinaryTarget(player,target)&&dev.combatprototype.attack.ForcedHealthDamage.resolve(target)==null){player.attack(target);return;}
        if (dev.combatprototype.attack.OrdinaryMelee.perform(player)) return;
        if (validOrdinaryTarget(player, target)) {
            player.attack(target);
        } else {
            // Match vanilla's missed swing: an attempted attack consumes the attack-strength ticker.
            player.resetAttackStrengthTicker();
        }
    }

    private static boolean validOrdinaryTarget(ServerPlayer player, Entity target) {
        if (target == null || target == player || !target.isAlive() || !target.isPickable() || !player.hasLineOfSight(target)) return false;
        double reach = player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE);
        Vec3 from = player.getEyePosition();
        Vec3 to = from.add(player.getLookAngle().scale(reach));
        // Require the requested target to intersect the server's current aim, within ordinary entity reach.
        return target.getBoundingBox().inflate(target.getPickRadius()).clip(from, to).isPresent()
                || target.getBoundingBox().contains(from);
    }

    public static void cancel(ServerPlayer player) {
        TimeStopSwordTap.cancel(player);
        TimeStopGrabManager.cancelPending(player);
        clearCharge(player, "external_cancel");
    }

    private static void clearCharge(ServerPlayer player, String reason) {
        SwordTap tap = SWORD_TAPS.remove(player.getUUID());
        if (tap != null) sendInactive(player, tap.token());
        ActiveCharge charge = ACTIVE.remove(player.getUUID());
        if (charge != null && charge.crossbow != null) charge.crossbow.cancel();
        if (charge != null) CombatDiagnostics.log("server charge end player={} token={} reason={} elapsed={}", player.getUUID(), charge.session.token(), reason, progress(charge, player.level().getGameTime()));
        ChargeControl.removeSpeed(player);
        if (charge != null) sendInactive(player, charge.session.token());
    }

    private static void sendInactive(ServerPlayer player, long token) {
        PacketDistributor.sendToPlayer(player, new ChargeStatePayload(token, ChargeKind.NONE.ordinal(), 0, 0));
    }

    private static void sync(ServerPlayer player, ActiveCharge charge) {
        PacketDistributor.sendToPlayer(player, new ChargeStatePayload(charge.session.token(), charge.session.kind().ordinal(),
                progress(charge, player.level().getGameTime()), charge.progress == null ? threshold(charge.session.kind()) : charge.progress.required()));
    }

    private static int progress(ActiveCharge charge, long now) {
        return charge.progress == null ? charge.session.elapsed(now) : charge.progress.advance(now);
    }

    @SubscribeEvent
    public static void damaged(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player
                && (event.getNewDamage() > 0 || event.getReduction(DamageContainer.Reduction.ABSORPTION) > 0))
            effectiveDirectHit(player, event.getSource());
    }

    /** Also reached by our direct health subtraction, which never posts a vanilla damage event. */
    public static void effectiveDirectHit(ServerPlayer player, DamageSource source) {
        ActiveCharge charge = ACTIVE.get(player.getUUID());
        if (charge == null || charge.progress == null || charge.crouchTapOnly || !stillEligible(player, charge)
                || ParryDamageRules.classify(player, source) != ParryDamageRules.Kind.DIRECT
                || ACTIVE.get(player.getUUID()) != charge || !stillEligible(player, charge)) return;
        int delta = charge.session.kind() == ChargeKind.PUNCH ? CombatConfig.PUNCH_DAMAGE_BOOST_TICKS.get()
                : -CombatConfig.SWORD_DAMAGE_LOSS_TICKS.get();
        if (charge.progress.adjustOnHit(player.level().getGameTime(), delta)) sync(player, charge);
    }

    @SubscribeEvent
    public static void tick(PlayerTickEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ActiveCharge charge = ACTIVE.get(player.getUUID());
        if (charge == null) {
            SwordTap tap = SWORD_TAPS.get(player.getUUID());
            if (tap != null && !tap.eligible(player)) clearCharge(player, "ordinary_sword_press_invalid");
            // Also repairs an old saved modifier left by a previous interrupted session.
            ChargeControl.removeSpeed(player);
            return;
        }
        long now = player.level().getGameTime();
        String failure = eligibilityFailure(player, charge);
        if (failure != null || now - charge.lastHeartbeat > HEARTBEAT_TIMEOUT_TICKS) {
            TimeStopGrabManager.cancelPending(player);
            clearCharge(player, failure == null ? "heartbeat_timeout" : failure);
            return;
        }
        player.setSprinting(false);
        ChargeControl.applySpeed(player, charge.session.kind());
        int progress = progress(charge, now);
        if (charge.crossbow != null) charge.crossbow.advance(progress);
        if (charge.session.kind() == ChargeKind.SWORD && charge.progress.holdExpired(now, CombatConfig.SLASH_FULL_HOLD_TICKS.get())) {
            // Player ticks run before natural time-stop cleanup in ServerTick.Post. Both this and
            // the manual release consume the same session before starting the slash.
            release(player, charge, -1, System.nanoTime());
            return;
        }
        if (ACTIVE.get(player.getUUID()) == charge && (now & 3L) == 0) sync(player, charge);
    }

    @SubscribeEvent
    public static void attack(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer player
                && (isCharging(player) || SWORD_TAPS.containsKey(player.getUUID()) || CrossbowLock.canStart(player))) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void nativeUse(PlayerInteractEvent.RightClickItem event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ActiveCharge charge = ACTIVE.get(player.getUUID());
            if (charge != null && charge.crossbow != null) cancel(player);
        }
    }

    public static java.util.List<UUID> crossbowTargets(Player player) {
        ActiveCharge charge = ACTIVE.get(player.getUUID());
        return charge != null && charge.player == player && charge.crossbow != null ? charge.crossbow.targets() : java.util.List.of();
    }

    @SubscribeEvent
    public static void mount(EntityMountEvent event) {
        if (event.isMounting() && event.getEntityMounting() instanceof Player player && ChargeControl.isCharging(player)) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void teleport(EntityTeleportEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }

    @SubscribeEvent
    public static void died(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }

    @SubscribeEvent
    public static void changedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }

    @SubscribeEvent
    public static void changedMode(PlayerEvent.PlayerChangeGameModeEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }

    @SubscribeEvent
    public static void cloned(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer original) cancel(original);
        if (event.getEntity() instanceof ServerPlayer player) ChargeControl.removeSpeed(player);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            clearCharge(player, "logout");
            ChargeControl.removeSpeed(player);
            LAST_TOKENS.remove(player.getUUID());
        }
    }

    public static void cleanup(MinecraftServer server) {
        for (ActiveCharge charge : java.util.List.copyOf(ACTIVE.values())) clearCharge(charge.player, "server_stop");
        for (SwordTap tap : java.util.List.copyOf(SWORD_TAPS.values())) clearCharge(tap.player(), "server_stop");
        for (ServerPlayer player : server.getPlayerList().getPlayers()) ChargeControl.removeSpeed(player);
        ACTIVE.clear();
        LAST_TOKENS.clear();
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) { cleanup(event.getServer()); }

    private ChargeManager() { }
}
