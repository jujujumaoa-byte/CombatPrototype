package dev.combatprototype.charge;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.CombatDiagnostics;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.attack.BlackFlashWindow;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ChargeStatePayload;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.state.ChargeSession;
import dev.combatprototype.crossbow.CrossbowLock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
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
    // Kept after release/cancel to reject a replayed START; removed only at disconnect/server stop.
    private static final Map<UUID, Long> LAST_TOKENS = new HashMap<>();
    private static final long HEARTBEAT_TIMEOUT_TICKS = 60;

    private static final class ActiveCharge {
        final ServerPlayer player;
        final ChargeSession session;
        final int slot;
        final ItemStack weapon;
        final ResourceKey<Level> dimension;
        final boolean crouchTapOnly;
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
        if (input.token() <= 0 || input.action() < ChargeInputPayload.START || input.action() > ChargeInputPayload.KEEP_ALIVE) return;
        if (input.action() != ChargeInputPayload.KEEP_ALIVE) CombatDiagnostics.log(
                "server charge input player={} action={} token={} target={} yaw={} pitch={} hand={}",
                player.getUUID(), input.action(), input.token(), input.targetId(), player.getYRot(), player.getXRot(), player.getMainHandItem());
        if (input.action() == ChargeInputPayload.START) {
            start(player, input.token());
            return;
        }
        ActiveCharge charge = ACTIVE.get(player.getUUID());
        if (charge == null || charge.session.token() != input.token()) {
            if (input.action() == ChargeInputPayload.CANCEL) TimeStopGrabManager.cancelPending(player, input.token());
            return;
        }
        switch (input.action()) {
            case ChargeInputPayload.RELEASE -> release(player, charge, input.targetId());
            case ChargeInputPayload.CANCEL -> { TimeStopGrabManager.cancelPending(player); clearCharge(player, "client_cancel"); }
            case ChargeInputPayload.KEEP_ALIVE -> charge.lastHeartbeat = player.level().getGameTime();
            default -> { }
        }
    }

    private static void start(ServerPlayer player, long token) {
        if (token <= LAST_TOKENS.getOrDefault(player.getUUID(), 0L)) {
            CombatDiagnostics.log("server rejected replay player={} token={}", player.getUUID(), token); return;
        }
        LAST_TOKENS.put(player.getUUID(), token);
        clearCharge(player, "replaced_by_start");
        ChargeKind kind = WeaponClassifier.classifyCharge(player);
        CombatDiagnostics.log("start player={} token={} kind={} posture={} stunned={} blocked={} menu={}", player.getUUID(), token, kind,
                player.getPose(), StunManager.isStunned(player), CombatStatus.blocksActions(player), player.containerMenu == player.inventoryMenu);
        boolean crouchEntityTap = kind == ChargeKind.PUNCH && player.isShiftKeyDown()
                && dev.combatprototype.defense.TimeStopManager.isOwnerActive(player)
                && dev.combatprototype.attack.PunchHandler.targetOnRay(player, player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE), e -> e instanceof net.minecraft.world.entity.LivingEntity) != null;
        if (kind == ChargeKind.NONE || (kind == ChargeKind.PUNCH && player.isShiftKeyDown() && !crouchEntityTap)
                || StunManager.isStunned(player) || CombatStatus.blocksActions(player)
                || player.containerMenu != player.inventoryMenu || !ChargeControl.prepare(player)) {
            TimeStopGrabManager.cancelPending(player);
            sendInactive(player, token);
            return;
        }
        if (TimeStopGrabManager.onAttackPress(player, token)) {
            sendInactive(player, token); return;
        }
        ActiveCharge charge = new ActiveCharge(player, new ChargeSession(token, kind, player.level().getGameTime()));
        ACTIVE.put(player.getUUID(), charge);
        ChargeControl.applySpeed(player);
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
        return null;
    }

    private static void release(ServerPlayer player, ActiveCharge charge, int targetId) {
        String failure = eligibilityFailure(player, charge);
        boolean eligible = failure == null;
        int chargedTicks = elapsed(charge, player.level().getGameTime());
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
                && BlackFlashWindow.contains(chargedTicks, threshold(ChargeKind.PUNCH), CombatConfig.BLACK_FLASH_WINDOW.get());
        boolean full = (chargedTicks >= threshold(charge.session.kind()) || blackFlash) && !charge.crouchTapOnly;
        CombatDiagnostics.log("release player={} token={} kind={} elapsed={} required={} eligible={} full={} requestedTarget={}",
                player.getUUID(), charge.session.token(), charge.session.kind(), chargedTicks, threshold(charge.session.kind()), eligible, full, targetId);
        // Consume before invoking attack/event code. Reentrant callbacks and repeated RELEASE cannot fire twice.
        clearCharge(player, eligible ? "release_consumed" : "release_rejected:" + failure);
        if (!eligible) { TimeStopGrabManager.cancelPending(player); return; }
        player.swing(InteractionHand.MAIN_HAND, true);
        if (full) {
            TimeStopGrabManager.cancelPending(player);
            var release = new ChargedAttackReleasedEvent(player, charge.session.kind(), chargedTicks, charge.session.token(), blackFlash);
            NeoForge.EVENT_BUS.post(release);
            if (!release.isHandled()) player.displayClientMessage(Component.translatable("combatprototype.charge.released_pending"), true);
            return;
        }
        if (TimeStopGrabManager.deferShortRelease(player, charge.session.token(), targetId)) return;
        ordinaryAttack(player, targetId);
    }

    /** Executes a buffered short release through the same authoritative ordinary-target gate. */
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
        TimeStopGrabManager.cancelPending(player);
        clearCharge(player, "external_cancel");
    }

    private static void clearCharge(ServerPlayer player, String reason) {
        ActiveCharge charge = ACTIVE.remove(player.getUUID());
        if (charge != null && charge.crossbow != null) charge.crossbow.cancel();
        if (charge != null) CombatDiagnostics.log("server charge end player={} token={} reason={} elapsed={}", player.getUUID(), charge.session.token(), reason, elapsed(charge, player.level().getGameTime()));
        ChargeControl.removeSpeed(player);
        if (charge != null) sendInactive(player, charge.session.token());
    }

    private static void sendInactive(ServerPlayer player, long token) {
        PacketDistributor.sendToPlayer(player, new ChargeStatePayload(token, ChargeKind.NONE.ordinal(), 0, 0));
    }

    private static void sync(ServerPlayer player, ActiveCharge charge) {
        PacketDistributor.sendToPlayer(player, new ChargeStatePayload(charge.session.token(), charge.session.kind().ordinal(),
                elapsed(charge, player.level().getGameTime()), threshold(charge.session.kind())));
    }

    private static int elapsed(ActiveCharge charge, long now) {
        return charge.session.elapsed(now);
    }

    @SubscribeEvent
    public static void tick(PlayerTickEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ActiveCharge charge = ACTIVE.get(player.getUUID());
        if (charge == null) {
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
        ChargeControl.applySpeed(player);
        if (charge.crossbow != null) charge.crossbow.advance(elapsed(charge, now));
        if (ACTIVE.get(player.getUUID()) == charge && (now & 3L) == 0) sync(player, charge);
    }

    @SubscribeEvent
    public static void attack(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && (isCharging(player) || CrossbowLock.canStart(player))) event.setCanceled(true);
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
        for (ServerPlayer player : server.getPlayerList().getPlayers()) ChargeControl.removeSpeed(player);
        ACTIVE.clear();
        LAST_TOKENS.clear();
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) { cleanup(event.getServer()); }

    private ChargeManager() { }
}
