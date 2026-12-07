package dev.combatprototype.network;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.PerfectDodgeEvent;
import dev.combatprototype.rage.RedEyeRevolt;
import dev.combatprototype.threat.ThreatEvents;
import dev.combatprototype.ultimate.LongCooldownLedger;
import dev.combatprototype.ultimate.UltimateCooldown;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = CombatMod.ID)
public final class CombatPresentation {
    public record Cooldowns(long voidDomain, long garden, long ultimate) {}

    public static Cooldowns cooldowns(ServerPlayer player) {
        long legacy = Math.max(UltimateCooldown.deadline(player, UltimateCooldown.Kind.DIMENSION_CUT),
                UltimateCooldown.deadline(player, UltimateCooldown.Kind.BODYSLAM));
        return new Cooldowns(LongCooldownLedger.storedDeadline(player, LongCooldownLedger.Kind.VOID),
                LongCooldownLedger.storedDeadline(player, LongCooldownLedger.Kind.GARDEN),
                Math.max(legacy, LongCooldownLedger.storedDeadline(player, LongCooldownLedger.Kind.ULTIMATE)));
    }

    public static boolean supports(ServerPlayer player, CustomPacketPayload.Type<?> type) {
        return connected(player) && player.connection.hasChannel(type);
    }

    private static boolean connected(ServerPlayer player) {
        return !(player instanceof FakePlayer) && player.connection != null && player.connection.getConnection().channel() != null
                && !player.hasDisconnected() && player.connection.isAcceptingMessages();
    }

    public static boolean send(ServerPlayer player, CustomPacketPayload payload) {
        try {
            if (!supports(player, payload.type())) return false;
            PacketDistributor.sendToPlayer(player, payload);
            return true;
        } catch (RuntimeException failure) {
            LogUtils.getLogger().debug("Unable to send presentation {} to {}", payload.type().id(), player.getUUID(), failure);
            return false;
        }
    }

    public static void notice(ServerPlayer player, Component message) {
        try {
            if (connected(player)) player.displayClientMessage(message, true);
        } catch (RuntimeException failure) {
            LogUtils.getLogger().debug("Unable to send combat input feedback to {}", player.getUUID(), failure);
        }
    }

    @SubscribeEvent
    public static void redEye(RedEyeRevolt.PhaseChanged event) {
        var core = event.core();
        if (!(core.level() instanceof ServerLevel level)) return;
        var current = event.snapshot();
        var previous = event.previous();
        var warning = warning(core, level, current);
        if (warning == null && (previous == null || previous.phase() != RedEyeRevolt.Phase.WARNING)) return;
        var payload = warning != null ? warning : new RedEyePresentationPayload(level.dimension().location(),
                core.getId(), core.getUUID(), false, 0, 0, Vec3.ZERO);
        for (var viewer : level.getChunkSource().chunkMap.getPlayersWatching(core)) sendRedEye(viewer, core, payload);
    }

    @SubscribeEvent
    public static void tracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer viewer) || !(event.getTarget() instanceof LivingEntity core)
                || !(core.level() instanceof ServerLevel level)) return;
        var payload = warning(core, level, RedEyeRevolt.snapshot(core));
        if (payload != null) sendRedEye(viewer, core, payload);
    }

    private static RedEyePresentationPayload warning(LivingEntity core, ServerLevel level, RedEyeRevolt.Snapshot state) {
        if (state == null || state.phase() != RedEyeRevolt.Phase.WARNING) return null;
        long remaining = state.decisionTick() - ThreatEvents.now(level.getServer());
        return remaining <= 0 ? null : new RedEyePresentationPayload(level.dimension().location(),
                core.getId(), core.getUUID(), true, (int) remaining, state.decisionTick(), core.getEyePosition());
    }

    private static void sendRedEye(ServerPlayer viewer, LivingEntity core, RedEyePresentationPayload payload) {
        try {
            if (supports(viewer, RedEyePresentationPayload.TYPE)) {
                send(viewer, payload);
            } else if (payload.warning() && connected(viewer) && viewer.distanceToSqr(core.getX(), core.getEyeY(), core.getZ()) < 256) {
                var sound = BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.EVOKER_PREPARE_ATTACK);
                viewer.connection.send(new ClientboundSoundPacket(sound, core.getSoundSource(),
                        core.getX(), core.getEyeY(), core.getZ(), 0.8F, 1.25F, ThreadLocalRandom.current().nextLong()));
            }
        } catch (RuntimeException failure) {
            LogUtils.getLogger().debug("Unable to send red-eye warning to {}", viewer.getUUID(), failure);
        }
    }

    @SubscribeEvent
    public static void perfectDodge(PerfectDodgeEvent event) {
        var player = event.player;
        if (!(player.level() instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        var position = player.position();
        float yaw = event.attacker == null ? player.getYRot() : (float) Math.toDegrees(
                Math.atan2(position.x - event.attacker.getX(), event.attacker.getZ() - position.z));
        var payload = new PerfectDodgePresentationPayload(level.dimension().location(), player.getId(),
                player.getUUID(), event.windowStarted, position, yaw);
        send(player, payload);
        for (var viewer : level.getChunkSource().chunkMap.getPlayersWatching(player)) {
            if (viewer != player) send(viewer, payload);
        }
    }

    private CombatPresentation() {}
}
