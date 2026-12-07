package dev.combatprototype.visuals.domain;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/** Depth-only copy permits compositing over the current framebuffer without sampling a render attachment in use. */
final class DomainCompositor {
    record Sample(Vec3 center, Vec3 focus, float radius, float reach, float strength, float age, int mode) {}
    private static TextureTarget depth;
    private static boolean failed;

    static boolean available(Minecraft mc) {
        return !failed && DomainArt.volume != null && mc.getMainRenderTarget().getDepthTextureId() > 0;
    }

    static void draw(Minecraft mc, RenderLevelStageEvent event, List<Sample> samples) {
        if (samples.isEmpty() || !available(mc)) return;
        var main = mc.getMainRenderTarget();
        if (main.width <= 0 || main.height <= 0) return;
        var previousShader = RenderSystem.getShader();
        try {
            if (depth == null) depth = new TextureTarget(main.width, main.height, true, Minecraft.ON_OSX);
            else if (depth.width != main.width || depth.height != main.height) depth.resize(main.width, main.height, Minecraft.ON_OSX);
            depth.copyDepthFrom(main);
            main.bindWrite(false);
            ShaderInstance shader = DomainArt.volume;
            shader.setSampler("WorldDepth", depth.getDepthTextureId());
            shader.setSampler("Nebula", mc.getTextureManager().getTexture(DomainArt.NEBULA));
            shader.setSampler("Eclipse", mc.getTextureManager().getTexture(DomainArt.ECLIPSE));
            shader.safeGetUniform("InverseProjection").set(new Matrix4f(event.getProjectionMatrix()).invert());
            shader.safeGetUniform("InverseCamera").set(new Matrix4f(event.getModelViewMatrix()).invert());
            var camera = event.getCamera().getPosition();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(() -> shader);
            for (var sample : samples) {
                var center = sample.center.subtract(camera);
                var focus = sample.focus.subtract(camera);
                shader.safeGetUniform("CenterReach").set((float) center.x, (float) center.y, (float) center.z, sample.reach);
                shader.safeGetUniform("FocusStrength").set((float) focus.x, (float) focus.y, (float) focus.z, sample.strength);
                shader.safeGetUniform("DomainValues").set(sample.radius, sample.age, (float) sample.mode, 0F);
                var quad = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
                quad.addVertex(-1, -1, 0);
                quad.addVertex(1, -1, 0);
                quad.addVertex(1, 1, 0);
                quad.addVertex(-1, 1, 0);
                BufferUploader.drawWithShader(quad.buildOrThrow());
            }
        } catch (RuntimeException error) {
            failed = true;
            LogUtils.getLogger().warn("The domain depth pass failed. The field will use mesh and fog rendering.", error);
        } finally {
            main.bindWrite(false);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.disableBlend();
            RenderSystem.setShader(() -> previousShader);
        }
    }

    static void resourceReloaded() {
        failed = false;
        release();
    }

    static void release() {
        if (depth == null) return;
        depth.destroyBuffers();
        depth = null;
    }

    private DomainCompositor() {}
}
