package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.network.ParryClockProbePayload;
import dev.combatprototype.network.ParryClockReplyPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Last received server-tick beacon; no client-tick extrapolation or wall-clock prediction. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientParryClock {
    private static long epoch;
    private static long latestNonce;
    private static long latestServerTick;
    private static LocalPlayer owner;
    private static ResourceLocation dimension;

    public static long epoch() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player == owner && mc.level != null && dimension != null
                && dimension.equals(mc.level.dimension().location()) ? epoch : 0;
    }

    /** The beacon remains fixed during a server stall even when the client keeps rendering/ticking. */
    public static long inputTick() { return epoch() == 0 ? 0 : latestServerTick; }

    /** Called by the registered MAIN-thread handler, immediately replying to the probe. */
    public static void receive(ParryClockProbePayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.getConnection() == null || payload.epoch() <= 0
                || payload.nonce() <= 0 || payload.serverTick() < 0
                || !payload.dimension().equals(mc.level.dimension().location())) return;
        if (epoch() == payload.epoch() && payload.nonce() <= latestNonce) return;
        epoch = payload.epoch();
        latestNonce = payload.nonce();
        latestServerTick = payload.serverTick();
        owner = mc.player;
        dimension = payload.dimension();
        PacketDistributor.sendToServer(new ParryClockReplyPayload(epoch, latestNonce, latestServerTick));
    }

    public static void clear() { epoch = 0; latestNonce = 0; latestServerTick = 0; owner = null; dimension = null; }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone event) { clear(); }
    private ClientParryClock() {}
}
