package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.network.UltimateCooldownPayload;
import dev.combatprototype.ultimate.UltimateCooldown.Kind;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
final class ClientUltimateState {
    private static UltimateCooldownPayload cooldowns;

    static void receive(UltimateCooldownPayload packet) {
        var mc = Minecraft.getInstance();
        if (mc.level != null && mc.level.dimension().location().equals(packet.dimension())) cooldowns = packet;
    }
    static int remaining(Kind kind) {
        var mc = Minecraft.getInstance();
        if (cooldowns == null || mc.level == null || !mc.level.dimension().location().equals(cooldowns.dimension())) return 0;
        long deadline = kind == Kind.BODYSLAM ? cooldowns.bodyslam() : cooldowns.dimensionCut();
        long now = ClientParryClock.epoch() == 0 ? mc.level.getGameTime() : ClientParryClock.inputTick();
        return (int)Math.clamp(deadline - now, 0, Integer.MAX_VALUE);
    }
    @SubscribeEvent public static void hud(RenderGuiEvent.Post e) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui || !ClientParryState.isTimeStopped() && !mc.options.keyShift.isDown()) return;
        int cut = remaining(Kind.DIMENSION_CUT), slam = remaining(Kind.BODYSLAM);
        var g = e.getGuiGraphics();
        if (cut > 0 && cut == slam) {
            g.drawString(mc.font, Component.translatable("combatprototype.ultimate.shared_cd", (cut + 19) / 20),
                    8, g.guiHeight() - 56, 0xC6C5FF);
            return;
        }
        if (cut > 0) g.drawString(mc.font, Component.translatable("combatprototype.ultimate.dimension_cd", (cut + 19) / 20),
                8, g.guiHeight() - 56, 0xC6C5FF);
        if (slam > 0) g.drawString(mc.font, Component.translatable("combatprototype.ultimate.slam_cd", (slam + 19) / 20),
                8, g.guiHeight() - 44, 0xFFBD82);
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) { cooldowns = null; }
    private ClientUltimateState() {}
}
