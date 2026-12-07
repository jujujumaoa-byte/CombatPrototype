package dev.combatprototype.aim;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.DimensionCutInputPayload;
import dev.combatprototype.network.SlashAimPayload;
import dev.combatprototype.network.TargetLockInputPayload;
import dev.combatprototype.network.TargetLockStatePayload;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Single explicit server-approved target. This never invokes the attack or projectile systems. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class TargetLock {
    private static final double MOB_ASSIST = Math.cos(Math.toRadians(7)), PLAYER_ASSIST = Math.cos(Math.toRadians(4));
    private static final Map<ServerPlayer, State> PLAYERS = new IdentityHashMap<>();

    private static final class State {
        long sequence, scanAt = Long.MIN_VALUE, obscuredSince = -1;
        CombatTargets.Target target;
        boolean cameraAllowed;
    }

    public static void handle(ServerPlayer player, TargetLockInputPayload data) {
        if (player.getId() != data.playerId() || !player.level().dimension().location().equals(data.dimension())) return;
        State state = PLAYERS.computeIfAbsent(player, ignored -> new State());
        if (data.sequence() <= state.sequence) return;
        state.sequence = data.sequence();
        state.target = null;
        state.obscuredSince = -1;
        long now = player.level().getGameTime();
        if (data.targetId() >= 0 && canLock(player) && data.view() != null && data.view().valid() && now >= state.scanAt) {
            state.scanAt = now + 2;
            Entity body = player.serverLevel().getEntityOrPart(data.targetId());
            var candidate = AimGeometry.candidate(player, body);
            if (candidate != null && candidate.core().getUUID().equals(data.target())
                    && eligible(player, candidate, CombatConfig.TARGET_LOCK_RANGE.get())) {
                Vec3 camera = AimGeometry.cameraOrigin(player, data.view());
                if (camera != null && AimGeometry.visiblePoint(player, body.getBoundingBox(), camera, data.view().look(), AimGeometry.SEARCH_COSINE) != null) {
                    state.target = candidate;
                    state.cameraAllowed = cameraAllowed(candidate);
                }
            }
        }
        sync(player, state);
    }

    public static boolean canLock(ServerPlayer player) {
        return CombatConfig.COMBAT_AIM_ENABLED.get() && CombatConfig.TARGET_LOCK_ENABLED.get()
                && player.isAlive() && !player.isRemoved() && !player.isCreative() && !player.isSpectator()
                && player.containerMenu == player.inventoryMenu && !StunManager.isStunned(player) && !EntityFreezeManager.isFrozen(player);
    }

    private static boolean eligible(Player player, CombatTargets.Target target, double range) {
        return (!(target.core() instanceof Player) || CombatConfig.TARGET_LOCK_PVP.get())
                && AimGeometry.candidate(player, target.struck()) != null
                && AimGeometry.nearestDistanceSquared(player.getEyePosition(), target.struck().getBoundingBox()) <= range * range;
    }

    private static double keepRange() { return Math.max(CombatConfig.TARGET_LOCK_RANGE.get(), CombatConfig.TARGET_LOCK_KEEP_RANGE.get()); }

    private static boolean cameraAllowed(CombatTargets.Target target) {
        return !(target.core() instanceof Player) || CombatConfig.TARGET_LOCK_PVP_CAMERA.get();
    }

    public static boolean supports(CustomPacketPayload input) {
        return !(input instanceof DimensionCutInputPayload || input instanceof SlashAimPayload);
    }

    public static Vec3 assist(ServerPlayer player, AimGeometry.View view) {
        State state = PLAYERS.get(player);
        return state != null && canLock(player) ? assistPoint(player, state.target, view) : null;
    }

    public static Vec3 assistPoint(Player player, CombatTargets.Target target, AimGeometry.View view) {
        if (target == null || !eligible(player, target, keepRange())) return null;
        Vec3 camera = AimGeometry.cameraOrigin(player, view);
        return camera == null ? null : AimGeometry.visiblePoint(player, target.struck().getBoundingBox(), camera, view.look(),
                target.core() instanceof Player ? PLAYER_ASSIST : MOB_ASSIST);
    }

    /** Confirmed core for read-only diagnostics. No selection happens on tick. */
    public static Entity target(ServerPlayer player) {
        State state = PLAYERS.get(player);
        return state == null || state.target == null ? null : state.target.core();
    }

    @SubscribeEvent public static void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        State state = PLAYERS.get(player);
        if (state == null || state.target == null) return;
        var target = state.target;
        if (!canLock(player) || !eligible(player, target, keepRange())) { clear(player); return; }
        Vec3 eye = player.getEyePosition();
        long now = player.level().getGameTime();
        if (AimGeometry.visiblePoint(player, target.struck().getBoundingBox(), eye, player.getLookAngle(), -1.000001) != null) {
            state.obscuredSince = -1;
        } else {
            if (state.obscuredSince < 0) state.obscuredSince = now;
            if (now - state.obscuredSince + 1 >= CombatConfig.TARGET_LOCK_OCCLUSION.get()) { clear(player); return; }
        }
        if (state.cameraAllowed != cameraAllowed(target)) {
            state.cameraAllowed = cameraAllowed(target);
            sync(player, state);
        }
    }

    private static void clear(ServerPlayer player) {
        State state = PLAYERS.get(player);
        if (state == null || state.target == null) return;
        state.target = null;
        state.obscuredSince = -1;
        sync(player, state);
    }

    private static void sync(ServerPlayer player, State state) {
        if (player.connection == null || player.connection.getConnection().channel() == null
                || !player.connection.hasChannel(TargetLockStatePayload.TYPE)) return;
        var target = state.target;
        PacketDistributor.sendToPlayer(player, new TargetLockStatePayload(state.sequence, player.level().dimension().location(),
                player.getId(), target == null ? -1 : target.struck().getId(), target == null ? null : target.core().getUUID(),
                target != null && target.core() instanceof Player, target != null && state.cameraAllowed));
    }

    @SubscribeEvent public static void death(LivingDeathEvent e) { if (!e.isCanceled() && e.getEntity() instanceof ServerPlayer p) clear(p); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { if (e.getEntity() instanceof ServerPlayer p) clear(p); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { PLAYERS.remove(e.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone e) { PLAYERS.remove(e.getOriginal()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) { PLAYERS.clear(); }
    private TargetLock() {}
}
