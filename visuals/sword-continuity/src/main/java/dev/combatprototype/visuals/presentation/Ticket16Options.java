package dev.combatprototype.visuals.presentation;

import dev.combatprototype.network.AwakeningPresentationPayload;
import dev.combatprototype.network.RatingPresentationPayload;
import dev.combatprototype.visuals.VisualsMod;
import dev.combatprototype.visuals.client.VisualConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.ModConfigSpec.ConfigValue;

@EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT)
public final class Ticket16Options {
    static final String KEY = "combatprototype_presentation.";
    private static ClientLevel level;
    private static LocalPlayer player;
    private static long tick;

    @EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void client(FMLClientSetupEvent event) {
            RatingPresentationPayload.clientReceiver = CombatHud::receive;
            AwakeningPresentationPayload.clientReceiver = AwakeningPresentation::receive;
            event.enqueueWork(() -> ModList.get().getModContainerById(VisualsMod.ID).ifPresent(container -> {
                if (container.getCustomExtension(IConfigScreenFactory.class).isEmpty()) {
                    container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
                }
            }));
        }

        @SubscribeEvent
        public static void reload(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) resources -> clear(false));
        }
    }

    public static boolean cuesAudio() {
        return !bare() && value(VisualConfig.PRESENTATION_AUDIO) && value(VisualConfig.SOUNDS)
                && value(VisualConfig.VOLUME) > 0;
    }

    public static boolean strongLight() {
        return !bare() && value(VisualConfig.PRESENTATION_STRONG_LIGHT) && !value(VisualConfig.REDUCED_FLASH);
    }

    public static boolean particles() {
        return !bare() && value(VisualConfig.PRESENTATION_PARTICLES) && value(VisualConfig.PARTICLE_BUDGET) > 0;
    }

    public static boolean bare() {
        return value(VisualConfig.PRESENTATION_BARE);
    }

    static boolean edge() {
        return !bare() && value(VisualConfig.AWAKENING_EDGE) && value(VisualConfig.SCREEN);
    }

    static boolean text(boolean rescue) {
        return !bare() && value(rescue ? VisualConfig.AWAKENING_RESCUE_TEXT : VisualConfig.AWAKENING_TEXT);
    }

    static boolean textShake() {
        return !bare() && value(VisualConfig.AWAKENING_TEXT_SHAKE);
    }

    static boolean textDisturbance() {
        return textShake() && !value(VisualConfig.REDUCED_FLASH);
    }

    static boolean pose() {
        return value(VisualConfig.ANIMATIONS);
    }

    static float volume() {
        return value(VisualConfig.VOLUME).floatValue();
    }

    private static <T> T value(ConfigValue<T> option) {
        return VisualConfig.SPEC.isLoaded() ? option.get() : option.getDefault();
    }

    static boolean accepts(ResourceLocation dimension) {
        var mc = Minecraft.getInstance();
        syncContext(mc);
        return level != null && player != null && !player.isRemoved() && !player.isSpectator()
                && level.dimension().location().equals(dimension);
    }

    static boolean visible(Minecraft mc) {
        return level != null && level == mc.level && player != null && player == mc.player
                && player.isAlive() && !player.isSpectator() && !mc.options.hideGui && mc.screen == null;
    }

    static long tick() {
        return tick;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        syncContext(mc);
        if (player == null || level == null) return;
        if (player.isRemoved() || player.isSpectator() || player.deathTime > 0) {
            clear(false);
            return;
        }
        if (!mc.isPaused()) tick++;
        CombatHud.tick(mc);
        AwakeningPresentation.tick(mc);
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear(true);
        level = null;
        player = null;
    }

    @SubscribeEvent
    public static void clone(ClientPlayerNetworkEvent.Clone event) {
        clear(true);
        level = null;
        player = null;
    }

    private static void syncContext(Minecraft mc) {
        if (level == mc.level && player == mc.player) return;
        clear(true);
        level = mc.level;
        player = mc.player;
    }

    private static void clear(boolean newSession) {
        CombatHud.clear(newSession);
        AwakeningPresentation.clear(newSession);
    }

    private Ticket16Options() {}
}
