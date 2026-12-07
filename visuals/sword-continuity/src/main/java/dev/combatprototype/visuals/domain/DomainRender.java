package dev.combatprototype.visuals.domain;

import dev.combatprototype.network.DomainVisualPayload.Phase;
import dev.combatprototype.visuals.client.VisualConfig;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

@EventBusSubscriber(modid = DomainArt.MOD, value = Dist.CLIENT)
final class DomainRender {
    @SubscribeEvent public static void world(RenderLevelStageEvent event) {
        if (!VisualConfig.DOMAIN_VISUALS.get()) return;
        var stage = event.getStage();
        boolean terrain = stage == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS;
        if ((!terrain && stage != RenderLevelStageEvent.Stage.AFTER_LEVEL) || !DomainPresentation.visible()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        double now = DomainPresentation.time(mc.level, partial);
        Vec3 eye = event.getCamera().getPosition();
        var visible = DomainPresentation.near(eye, 104);
        var samples = new ArrayList<DomainCompositor.Sample>();
        for (var scene : visible) {
            var data = scene.state();
            if (terrain) {
                double amount = ink(scene, now);
                if (amount > .01) samples.add(new DomainCompositor.Sample(data.center(), data.focus(), data.radius(),
                        (float) (data.radius() * amount), 1, (float) scene.age(now), 0));
            }
            if (terrain && scene.phase() == Phase.VOID_EXPAND && scene.voidStrength(now) > .002) {
                samples.add(new DomainCompositor.Sample(data.center(), data.focus(), data.radius(), (float) scene.voidReach(now),
                        (float) scene.voidStrength(now), (float) scene.age(now), 1));
            }
        }
        DomainCompositor.draw(mc, event, samples);
        if (!terrain) DomainGeometry.draw(mc, event, visible, partial, now);
    }

    private static double ink(DomainPresentation.Scene scene, double now) {
        return switch (scene.phase()) {
            case GARDEN_BUILD -> DomainPresentation.smooth(scene.build(now) / .85);
            case GARDEN_ACTIVE -> 1;
            case GARDEN_ABORT -> DomainPresentation.smooth(scene.state().progress() / .85) * (1 - DomainPresentation.smooth(scene.fraction(now)));
            case GARDEN_END -> 1 - DomainPresentation.smooth((scene.fraction(now) - .13) / .83);
            default -> 0;
        };
    }

    private static float localInk(Vec3 camera, double now) {
        float weight = 0;
        for (var scene : DomainPresentation.scenes()) {
            double ink = ink(scene, now);
            double distance = camera.distanceTo(scene.state().center());
            weight = Math.max(weight, (float) (ink * DomainPresentation.smooth((scene.state().radius() * ink - distance) / 2)));
        }
        return weight;
    }

    @SubscribeEvent public static void fogColor(ViewportEvent.ComputeFogColor event) {
        if (!VisualConfig.DOMAIN_VISUALS.get()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || event.getCamera().getFluidInCamera() != FogType.NONE) return;
        double now = DomainPresentation.time(mc.level, (float) event.getPartialTick());
        float strength = localInk(event.getCamera().getPosition(), now);
        if (strength <= 0 || DomainCompositor.available(mc)) return;
        event.setRed(Mth.lerp(strength, event.getRed(), .043F));
        event.setGreen(Mth.lerp(strength, event.getGreen(), .040F));
        event.setBlue(Mth.lerp(strength, event.getBlue(), .072F));
    }

    @SubscribeEvent public static void fogDistance(ViewportEvent.RenderFog event) {
        if (!VisualConfig.DOMAIN_VISUALS.get()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || event.getType() != FogType.NONE || event.getMode() != FogRenderer.FogMode.FOG_TERRAIN
                || DomainCompositor.available(mc)) return;
        double now = DomainPresentation.time(mc.level, (float) event.getPartialTick());
        float strength = localInk(event.getCamera().getPosition(), now);
        if (strength <= 0) return;
        event.setNearPlaneDistance(Mth.lerp(strength, event.getNearPlaneDistance(), 3));
        event.setFarPlaneDistance(Mth.lerp(strength, event.getFarPlaneDistance(), 16));
        event.setCanceled(true);
    }

    @SubscribeEvent public static void title(RenderGuiEvent.Post event) {
        if (!VisualConfig.DOMAIN_VISUALS.get()) return;
        var mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.level == null || mc.player == null) return;
        double now = DomainPresentation.time(mc.level, event.getPartialTick().getGameTimeDeltaPartialTick(false));
        DomainPresentation.Scene title = null;
        for (var scene : DomainPresentation.scenes()) {
            boolean garden = scene.phase() == Phase.GARDEN_ACTIVE;
            if (!garden && scene.phase() != Phase.VOID_EXPAND || scene.age(now) >= (garden ? 50 : 36)) continue;
            var data = scene.state();
            boolean caster = data.caster().equals(mc.player.getUUID());
            if (!caster && mc.player.distanceToSqr(data.center()) > data.radius() * data.radius()) continue;
            if (title == null || caster) title = scene;
        }
        if (title == null) return;
        boolean garden = title.phase() == Phase.GARDEN_ACTIVE;
        double age = title.age(now);
        double strength = DomainPresentation.smooth((age + .18) / 4) * (1 - DomainPresentation.smooth((age - (garden ? 34 : 22)) / 14));
        int alpha = (int) (strength * 244);
        if (alpha <= 5) return;
        var graphics = event.getGuiGraphics();
        String name = garden ? "沉影庭界" : "寂念空域";
        int top = Math.max(10, (graphics.guiHeight() - name.length() * 15) / 3);
        graphics.pose().pushPose();
        graphics.pose().translate(graphics.guiWidth() - 40, top, 0);
        graphics.pose().scale(1.55F, 1.55F, 1);
        for (int i = 0; i < name.length(); i++)
            graphics.drawString(mc.font, name.substring(i, i + 1), 0, i * 10, alpha << 24 | 0xEEE9FA, true);
        graphics.pose().popPose();
        String label = "領域展開";
        for (int i = 0; i < label.length(); i++)
            graphics.drawString(mc.font, label.substring(i, i + 1), graphics.guiWidth() - 20, top + i * 9, alpha << 24 | 0xCEC4E4, true);
    }

    private DomainRender() {}
}
