package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.combatprototype.visuals.VisualsMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** Small same-phase cues for dark scenes and first-person views without supported geometry. */
@EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT)
public final class BStepProtectionMarks {
    private static final RenderType MARK = RenderType.create("combatprototype_b_step_mark",
            DefaultVertexFormat.POSITION_COLOR_NORMAL, VertexFormat.Mode.LINES, 256, false, false,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_LINES_SHADER)
                    .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setCullState(RenderStateShard.NO_CULL)
                    .createCompositeState(false));

    private static MultiBufferSource.BufferSource worldBuffers;
    private static boolean handGeometryDrawn;

    @SubscribeEvent
    public static void startFrame(RenderFrameEvent.Pre event) {
        handGeometryDrawn = false;
    }

    public static void firstPersonDrawn(Entity player) {
        if (!handGeometryDrawn && player == Minecraft.getInstance().player) handGeometryDrawn = true;
    }

    @SubscribeEvent
    public static void firstPerson(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.options.hideGui || mc.getCameraEntity() != player
                || !mc.options.getCameraType().isFirstPerson() || mc.gameRenderer.getMainCamera().isDetached()) return;
        if (handGeometryDrawn && !(darkMarkEnabled() && lowLight(player))) return;
        float strength = BStepProtectionTint.strength(player);
        if (strength <= 0) return;
        var gui = event.getGuiGraphics();
        int x = gui.guiWidth() / 2 + 9;
        int y = gui.guiHeight() / 2 + 5;
        gui.fill(x, y, x + 2, y + 4, Math.round(175 * strength) << 24 | 0xA0A0A5);
    }

    @SubscribeEvent
    public static void world(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES
                || !BStepProtectionTint.enabled() || !darkMarkEnabled()) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        var camera = event.getCamera();
        var cameraPos = camera.getPosition();
        var left = camera.getLeftVector();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (var player : mc.level.players()) {
            if ((player == camera.getEntity() && !camera.isDetached()) || player.isInvisible()
                    || player.distanceToSqr(cameraPos) >= 24 * 24 || !lowLight(player)
                    || !mc.getEntityRenderDispatcher().shouldRender(player, event.getFrustum(),
                    cameraPos.x, cameraPos.y, cameraPos.z)) continue;
            float strength = BStepProtectionTint.strength(player);
            if (strength <= 0) continue;
            var center = player.getPosition(partial).add(0, player.getBbHeight() * .63, 0);
            // Prevent the side ticks from peeking around an opaque corner that hides the actor.
            if (mc.level.clip(new ClipContext(cameraPos, center, ClipContext.Block.VISUAL,
                    ClipContext.Fluid.NONE, mc.player)).getType() != HitResult.Type.MISS) continue;
            if (worldBuffers == null) worldBuffers = MultiBufferSource.immediate(new ByteBufferBuilder(256));
            var vertices = worldBuffers.getBuffer(MARK);
            var origin = center.subtract(cameraPos);
            double offset = player.getBbWidth() * .8;
            var side = new Vec3(left.x * offset, left.y * offset, left.z * offset);
            lightEdge(vertices, event.getPoseStack().last(), origin.add(side), strength);
            lightEdge(vertices, event.getPoseStack().last(), origin.subtract(side), strength);
        }
        if (worldBuffers != null) worldBuffers.endBatch(MARK);
    }

    private static void lightEdge(VertexConsumer vertices, PoseStack.Pose pose, Vec3 position, float strength) {
        int tone = Math.round(155 * strength) << 24 | 0x9A9A9E;
        float x = (float) position.x;
        float y = (float) position.y;
        float z = (float) position.z;
        vertices.addVertex(pose, x, y - .08F, z).setColor(tone).setNormal(pose, 0, 1, 0);
        vertices.addVertex(pose, x, y + .08F, z).setColor(tone).setNormal(pose, 0, 1, 0);
    }

    private static boolean darkMarkEnabled() {
        var option = VisualConfig.UX04_DARK_MARK;
        return VisualConfig.SPEC.isLoaded() ? option.get() : option.getDefault();
    }

    private static boolean lowLight(AbstractClientPlayer player) {
        return player.level().getMaxLocalRawBrightness(player.blockPosition().above()) <= 6;
    }

    private BStepProtectionMarks() {}
}
