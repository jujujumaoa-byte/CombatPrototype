package dev.combatprototype.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import java.io.IOException;
import java.util.EnumMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import org.slf4j.Logger;

/** Drawn exclusively by ClientDimensionCutState.hud; resource reloads may restore the PNG path. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class DimensionCutHudRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final EnumMap<DimensionCutHud.Appearance, ResourceLocation> TEXTURES = new EnumMap<>(DimensionCutHud.Appearance.class);
    private static boolean resourcesReady, texturesChecked;

    static {
        for (var appearance : DimensionCutHud.Appearance.values()) {
            if (appearance.texturePath() != null)
                TEXTURES.put(appearance, ResourceLocation.fromNamespaceAndPath(CombatMod.ID, appearance.texturePath()));
        }
    }

    @SubscribeEvent public static void registerReload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) DimensionCutHudRenderer::reload);
    }

    private static void reload(ResourceManager manager) {
        resourcesReady = false;
        texturesChecked = false;
        try {
            for (var texture : TEXTURES.values()) {
                try (var input = manager.getResourceOrThrow(texture).open(); var image = NativeImage.read(input)) {
                    if (image.getWidth() != DimensionCutHud.TEXTURE_WIDTH || image.getHeight() != DimensionCutHud.TEXTURE_HEIGHT)
                        throw new IOException("Expected 512x96 HUD texture: " + texture);
                }
            }
            resourcesReady = true;
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Dimension cut HUD PNGs unavailable; using the procedural bar until a successful resource reload", failure);
        }
    }

    private static boolean texturesReady() {
        if (!resourcesReady || texturesChecked) return resourcesReady;
        try {
            var manager = Minecraft.getInstance().getTextureManager();
            for (var texture : TEXTURES.values()) {
                manager.getTexture(texture);
                // The initial getTexture call can return its attempted SimpleTexture even if registration failed.
                if (manager.getTexture(texture, null) == MissingTextureAtlasSprite.getTexture())
                    throw new IllegalStateException("HUD texture failed to load: " + texture);
            }
            texturesChecked = true;
        } catch (RuntimeException failure) {
            resourcesReady = false;
            LOGGER.warn("Dimension cut HUD texture loading failed; using the procedural bar until resource reload", failure);
        }
        return resourcesReady;
    }

    public static void render(GuiGraphics graphics, DimensionCutHud.View view) {
        if (!view.visible()) return;
        Minecraft mc = Minecraft.getInstance();
        int color = 0xFF000000 | ((int) (185 - 150 * view.progress()) << 16)
                | ((int) (220 - 65 * view.progress()) << 8) | 0xFF;
        int textY;
        if (texturesReady()) {
            int width = Math.min(256, Math.max(1, graphics.guiWidth() - 16));
            int height = Math.max(1, Math.round(width * (float) DimensionCutHud.TEXTURE_HEIGHT / DimensionCutHud.TEXTURE_WIDTH));
            int left = (graphics.guiWidth() - width) / 2;
            int top = Math.max(0, Math.min(graphics.guiHeight() / 2 + 56, graphics.guiHeight() - height - 14));
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            try {
                var base = view.appearance() == DimensionCutHud.Appearance.PROGRESS ? DimensionCutHud.Appearance.EMPTY : view.appearance();
                graphics.blit(TEXTURES.get(base), left, top, width, height, 0, 0,
                        DimensionCutHud.TEXTURE_WIDTH, DimensionCutHud.TEXTURE_HEIGHT,
                        DimensionCutHud.TEXTURE_WIDTH, DimensionCutHud.TEXTURE_HEIGHT);
                if (view.appearance() == DimensionCutHud.Appearance.PROGRESS) {
                    int fillLeft = Math.round(width * (float) DimensionCutHud.FILL_X / DimensionCutHud.TEXTURE_WIDTH);
                    int fillRight = Math.round(width * (float) (DimensionCutHud.FILL_X + DimensionCutHud.FILL_WIDTH) / DimensionCutHud.TEXTURE_WIDTH);
                    int fillTop = Math.round(height * (float) DimensionCutHud.FILL_Y / DimensionCutHud.TEXTURE_HEIGHT);
                    int fillBottom = Math.round(height * (float) (DimensionCutHud.FILL_Y + DimensionCutHud.FILL_HEIGHT) / DimensionCutHud.TEXTURE_HEIGHT);
                    int fillWidth = view.fillWidth(fillRight - fillLeft);
                    if (fillWidth > 0 && fillBottom > fillTop)
                        graphics.blit(TEXTURES.get(DimensionCutHud.Appearance.PROGRESS), left + fillLeft, top + fillTop,
                                fillWidth, fillBottom - fillTop, DimensionCutHud.FILL_X, DimensionCutHud.FILL_Y,
                                DimensionCutHud.PROGRESS_SAMPLE_WIDTH, DimensionCutHud.FILL_HEIGHT,
                                DimensionCutHud.TEXTURE_WIDTH, DimensionCutHud.TEXTURE_HEIGHT);
                }
            } finally {
                RenderSystem.disableBlend();
            }
            textY = top + height + 2;
        } else {
            // Original core HUD is the legal fallback; it is never drawn alongside the PNG HUD.
            int left = graphics.guiWidth() / 2 - 60, top = graphics.guiHeight() / 2 + 74;
            graphics.fill(left - 1, top - 1, left + 121, top + 7, 0xB0000000);
            graphics.fill(left, top, left + view.fillWidth(120), top + 6, color);
            textY = top + 10;
        }
        graphics.drawCenteredString(mc.font, Component.translatable("combatprototype.dimension_cut.charge", (int) (100 * view.progress())),
                graphics.guiWidth() / 2, textY, color);
    }

    private DimensionCutHudRenderer() {}
}
