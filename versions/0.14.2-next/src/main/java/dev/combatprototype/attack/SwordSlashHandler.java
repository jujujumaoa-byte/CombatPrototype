package dev.combatprototype.attack;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.aim.CombatFacing;
import dev.combatprototype.block.SlashBlockBreaker;
import dev.combatprototype.charge.SlashCooldown;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.network.SlashAimPayload;
import dev.combatprototype.network.SlashStatePayload;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** One authoritative session per released sword charge, consumed before any damage callbacks. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class SwordSlashHandler {
    private static final Map<UUID, Slash> ACTIVE = new HashMap<>();

    private static final class Slash {
        final ServerPlayer player;
        final long token, started;
        final int slot, duration;
        final ItemStack sword;
        final ResourceKey<Level> dimension;
        final YawRotationBudget rotation;
        final Set<UUID> hitCores = new HashSet<>();
        final double width, height, depth, maximumYaw;
        final float healthLoss;
        final boolean cameraAim;
        final int stunTicks;
        final dev.combatprototype.defense.PerfectCounterattack.Action counterattack;
        int sequence;
        double clientConsumed;
        double progress;
        Vec3 lastFeet;

        Slash(ServerPlayer player, long token, float releaseYaw, KnockbackSource knockbackSource, boolean cameraAim) {
            this.player = player; this.token = token;
            started = player.level().getGameTime();
            dimension = player.level().dimension();
            sword = player.getMainHandItem();
            slot = player.getInventory().selected;
            duration = CombatConfig.SLASH_WINDOW_TICKS.get();
            maximumYaw = CombatConfig.SLASH_MAX_YAW_DEGREES.get();
            rotation = new YawRotationBudget(releaseYaw, maximumYaw);
            width = CombatConfig.SLASH_WIDTH.get(); height = CombatConfig.SLASH_HEIGHT.get(); depth = CombatConfig.SLASH_DEPTH.get();
            healthLoss = CombatConfig.SLASH_HEALTH_LOSS.get().floatValue();
            stunTicks = CombatConfig.SLASH_STUN_TICKS.get();
            lastFeet = player.position();
            this.cameraAim = cameraAim;
            counterattack=dev.combatprototype.defense.PerfectCounterattack.begin(player,dev.combatprototype.defense.PerfectCounterattack.Kind.SLASH,knockbackSource);
        }
    }

    @SubscribeEvent public static void released(ChargedAttackReleasedEvent event) {
        if (event.kind() != ChargeKind.SWORD || event.isHandled()) return;
        event.markHandled();
        start(event.player(), event.token(), event.releaseYaw(), event.knockbackSource(), event.cameraAim());
    }

    /** Also usable by server integrations; normal input can reach this only after server charge validation. */
    public static boolean start(ServerPlayer player, long token) {
        return start(player, token, player.getYRot(), KnockbackSource.CHARGED_FULL, false);
    }

    private static boolean start(ServerPlayer player, long token, float releaseYaw, KnockbackSource knockbackSource, boolean cameraAim) {
        if (ACTIVE.containsKey(player.getUUID()) || !eligible(player) || SlashCooldown.remaining(player) > 0) return false;
        Slash slash = new Slash(player, token, releaseYaw, knockbackSource, cameraAim);
        ACTIVE.put(player.getUUID(), slash);
        SlashCooldown.start(player);
        CombatDiagnostics.log("slash begin player={} token={} feet={} yaw={} damage={}", player.getUUID(), token, player.position(), player.getYRot(), slash.healthLoss);
        player.resetAttackStrengthTicker();
        player.displayClientMessage(Component.translatable("combatprototype.slash.release"), true);
        sync(slash, slash.duration);
        sweep(slash, slash.rotation.yawDegrees(), slash.rotation.yawDegrees(), 0);
        return true;
    }

    private static boolean eligible(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !StunManager.isStunned(player) && !CombatStatus.blocksActions(player)
                && WeaponClassifier.classify(player.getMainHandItem()) == ChargeKind.SWORD
                && player.containerMenu == player.inventoryMenu;
    }
    private static boolean valid(Slash slash) {
        return eligible(slash.player) && slash.player.level().dimension().equals(slash.dimension)
                && slash.player.getInventory().selected == slash.slot && slash.player.getMainHandItem() == slash.sword
                // Vanilla movement across two ticks is small. A non-event teleport must not sweep a remote destination.
                && slash.lastFeet.distanceToSqr(slash.player.position()) <= 64;
    }
    public static boolean isSlashing(Player player) { return ACTIVE.containsKey(player.getUUID()); }
    public static float visualYaw(ServerPlayer player) {
        Slash slash = ACTIVE.get(player.getUUID());
        return slash != null && slash.player == player ? (float) slash.rotation.yawDegrees() : CombatAim.yaw(player);
    }
    public static double consumedDegrees(Player player) {
        Slash slash = ACTIVE.get(player.getUUID());
        return slash == null ? 0 : slash.rotation.consumedDegrees();
    }

    /** Every vanilla server yaw setter is gated, rather than comparing only start/end directions each tick. */
    public static float clampServerYaw(Entity entity, float requested) {
        if (!(entity instanceof ServerPlayer player) || player.level().isClientSide) return requested;
        Slash slash = ACTIVE.get(player.getUUID());
        if (slash == null || slash.cameraAim) return requested;
        if (!valid(slash)) { cancel(player); return requested; }
        if (player.level().getGameTime() - slash.started >= slash.duration) return (float) slash.rotation.yawDegrees();
        if (!Float.isFinite(requested)) return (float) slash.rotation.yawDegrees();
        double from = slash.rotation.yawDegrees();
        float accepted = (float) slash.rotation.applyYaw(requested);
        if (from != slash.rotation.yawDegrees()) sweep(slash, from, slash.rotation.yawDegrees(), progress(slash));
        // Attack/protection adapters can re-enter setYRot while the outer setter is still at HEAD.
        Slash current = ACTIVE.get(player.getUUID());
        return current == null ? accepted : (float) current.rotation.yawDegrees();
    }

    public static void acceptAim(ServerPlayer player, SlashAimPayload input) {
        Slash slash = ACTIVE.get(player.getUUID());
        if (slash == null || slash.cameraAim || input.token() != slash.token || input.sequence() <= slash.sequence
                || input.sequence() <= 0 || !Float.isFinite(input.yaw()) || !Double.isFinite(input.consumedDegrees())
                || input.consumedDegrees() < slash.clientConsumed || input.consumedDegrees() > slash.maximumYaw + 1.0E-4
                || !valid(slash) || player.level().getGameTime() - slash.started >= slash.duration) return;
        // A claimed cumulative total must at least cover this packet's actual shortest directional step.
        double step = Math.abs(Math.IEEEremainder(input.yaw() - slash.rotation.yawDegrees(), 360.0));
        // Vanilla move packets may have applied this sample already; they consume the same budget independently.
        if (input.consumedDegrees() + 1.0E-4 < slash.clientConsumed + step) return;
        slash.sequence = input.sequence();
        slash.clientConsumed = input.consumedDegrees();
        player.setYRot(input.yaw()); // The common mixin consumes the server's independent cumulative budget.
    }

    public static boolean acceptCameraAim(ServerPlayer player, SlashAimPayload input) {
        Slash slash = ACTIVE.get(player.getUUID());
        if (slash == null || !slash.cameraAim || input.token() != slash.token) return false;
        CombatAim.Direction aim = CombatAim.current(player);
        if (aim == null || input.sequence() <= slash.sequence || !valid(slash)
                || player.level().getGameTime() - slash.started >= slash.duration) return true;
        slash.sequence = input.sequence();
        double from = slash.rotation.yawDegrees();
        float accepted = (float) slash.rotation.applyYaw(aim.yaw());
        if (from != slash.rotation.yawDegrees()) {
            CombatFacing.begin(player, new CombatAim.Direction(aim.unit(), accepted, aim.pitch()), 3);
            sweep(slash, from, slash.rotation.yawDegrees(), progress(slash));
        }
        return true;
    }

    private static double progress(Slash slash) {
        return Math.clamp((double) (slash.player.level().getGameTime() - slash.started) / slash.duration, 0, 1);
    }

    private static void sweep(Slash slash, double fromYaw, double toYaw, double nextProgress) {
        if (ACTIVE.get(slash.player.getUUID()) != slash || !valid(slash)) return;
        ServerPlayer player = slash.player;
        Vec3 feet = player.position();
        SlashVolume volume = new SlashVolume(feet.x, feet.y, feet.z, fromYaw, slash.width, slash.height, slash.depth);
        var bounds = SlashSweep.broadBounds(volume);
        AABB search = new AABB(bounds.minX(), bounds.minY(), bounds.minZ(), bounds.maxX(), bounds.maxY(), bounds.maxZ()).inflate(1.0E-6);
        // NeoForge's Level.getEntities includes registered multipart children, even if their parent is outside this box.
        for (Entity struck : player.level().getEntities(player, search, target -> !target.isRemoved() && !target.isSpectator())) {
            if (!valid(slash) || ACTIVE.get(player.getUUID()) != slash) break;
            AABB box = struck.getBoundingBox();
            if (!SlashSweep.intersects(volume, toYaw, new SlashVolume.Bounds(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ))) continue;
            var target = ForcedHealthDamage.resolve(struck);
            if (target == null || target.core() == player || !target.core().isAlive() || target.core().isSpectator()
                    || target.core().level() != player.level() || slash.hitCores.contains(target.core().getUUID())) continue;
            if (target.core() instanceof Player other && (!player.server.isPvpAllowed() || !player.canHarmPlayer(other))) continue;
            // Reserve before an externally supplied attack listener or health adapter can re-enter this handler.
            slash.hitCores.add(target.core().getUUID());
            if (!CommonHooks.onPlayerAttackTarget(player, struck)) continue;
            float before = target.core().getHealth();
            SlashHit.Result result;
            try(var evidence=dev.combatprototype.defense.PerfectDodgeManager.attack(player,slash.counterattack.id)){
                result = SlashHit.resolve(player, struck, target, slash.healthLoss + slash.counterattack.bonus(target.core()));
            }
            CombatDiagnostics.log("slash hit type={} id={} core={} before={} after={} accepted={}", struck.getType(), struck.getId(), target.core().getUUID(), before, target.core().getHealth(), result);
            if (result == SlashHit.Result.HIT && target.core().isAlive())
                StunManager.stun(target.core(), slash.stunTicks);
            if (result != SlashHit.Result.REJECTED) slash.counterattack.effective(target.core(),
                    player.damageSources().playerAttack(player), result == SlashHit.Result.HIT);
        }
        if (valid(slash) && ACTIVE.get(player.getUUID()) == slash)
            SlashBlockBreaker.sweep(player, slash.sword, feet, fromYaw, toYaw, slash.progress, nextProgress);
        slash.progress = Math.max(slash.progress, nextProgress);
        slash.lastFeet = feet;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        for (Slash slash : new ArrayList<>(ACTIVE.values())) {
            if (!valid(slash)) { cancel(slash.player); continue; }
            long elapsed = slash.player.level().getGameTime() - slash.started;
            if (elapsed < 0 || elapsed > slash.duration) { cancel(slash.player); continue; }
            // Includes the closing boundary at exactly 2 ticks, then immediately retires this session.
            sweep(slash, slash.rotation.yawDegrees(), slash.rotation.yawDegrees(), progress(slash));
            if (elapsed >= slash.duration || !valid(slash)) cancel(slash.player);
        }
    }

    private static void sync(Slash slash, int remaining) {
        PacketDistributor.sendToPlayer(slash.player, new SlashStatePayload(slash.token, slash.dimension.location(), remaining,
                (float) slash.rotation.yawDegrees(), slash.maximumYaw));
    }
    public static void cancel(ServerPlayer player) {
        Slash slash = ACTIVE.remove(player.getUUID());
        if (slash != null) {slash.counterattack.close();sync(slash, 0);}
    }
    @SubscribeEvent public static void teleported(EntityTeleportEvent event) { if (event.getEntity() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void died(LivingDeathEvent event) { if (event.getEntity() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { if (event.getEntity() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { if (event.getEntity() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) { if (event.getEntity() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void cloned(PlayerEvent.Clone event) { if (event.getOriginal() instanceof ServerPlayer player) cancel(player); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { for(var slash:new ArrayList<>(ACTIVE.values()))cancel(slash.player); }
    private SwordSlashHandler() {}
}
