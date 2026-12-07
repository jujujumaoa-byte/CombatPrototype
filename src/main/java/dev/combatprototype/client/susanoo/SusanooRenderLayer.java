package dev.combatprototype.client.susanoo;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import dev.combatprototype.CombatMod;
import dev.combatprototype.client.ClientDerivedSkills;
import java.io.IOException;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.slf4j.Logger;

import dev.combatprototype.client.susanoo.SusanooMesh.Section;

/** The shell follows the actual player body part. The arm follows the held entity in world space. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class SusanooRenderLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation WHITE = ResourceLocation.fromNamespaceAndPath(
            CombatMod.ID, "susanoo/susanoo_white.png");
    private static final Quaternionf ASSET_AXES = orientation(
            new Vector3f(0, 0, -1), new Vector3f(1, 0, 0), new Vector3f(0, -1, 0));
    private static final Vector3f UP = new Vector3f(0, 0, 1);
    private static final int[] COLORS = {0x8858F7, 0xB181FF, 0x5934B1, 0xA967FF};
    private static final RenderType BONES = RenderType.entityTranslucentCull(WHITE);
    private static final RenderType EYE_FLASH = RenderType.entityTranslucentEmissive(WHITE, false);
    private static SusanooRenderLayer cameraLayer;
    private static GrabRender currentGrabRender;
    private final SusanooMesh mesh;

    private record GrabRender(AbstractClientPlayer player, PoseStack stack, ClientDerivedSkills.SusanooArm arm,
                              Matrix4f worldBasis, Vec3 renderOrigin) {}

    private SusanooRenderLayer(PlayerRenderer parent, SusanooMesh mesh) {
        super(parent);
        this.mesh = mesh;
    }

    @SubscribeEvent
    public static void addLayers(EntityRenderersEvent.AddLayers event) {
        cameraLayer = null;
        SusanooMesh mesh;
        try {
            mesh = SusanooMesh.read(SusanooMesh.class.getResourceAsStream(SusanooMesh.ASSET));
        } catch (IOException error) {
            LOGGER.error("Could not load the Susanoo rib and arm mesh", error);
            return;
        }
        for (var skin : event.getSkins()) {
            if (event.getSkin(skin) instanceof PlayerRenderer renderer) {
                var layer = new SusanooRenderLayer(renderer, mesh);
                renderer.addLayer(layer);
                if (cameraLayer == null) cameraLayer = layer;
            }
        }
        LOGGER.debug("Loaded {} Susanoo mesh pieces", mesh.pieces().size());
    }

    @EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
    public static final class FrameHooks {
        private static final java.util.Map<java.util.UUID, Integer> LAST_TARGET = new java.util.HashMap<>();
        private static final java.util.Set<java.util.UUID> EYES=new java.util.HashSet<>();
        private static final java.util.Set<java.util.UUID> EXTENDED = new java.util.HashSet<>();
        public static java.util.function.BiConsumer<String,Vec3> sound=(name,at)->{};
        private FrameHooks() {}

        @SubscribeEvent
        public static void soundCues(ClientTickEvent.Post event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) { LAST_TARGET.clear(); EXTENDED.clear(); EYES.clear(); return; }
            var seen = new java.util.HashSet<java.util.UUID>();
            for (var player : mc.level.players()) {
                var arm = ClientDerivedSkills.susanooArm(player, 0);
                var move=dev.combatprototype.client.TrialPoseView.motion(player,0);
                boolean bright=move!=null && "amaterasu_cover".equals(move.clip()) && move.seconds()*20>=8 && move.seconds()*20<10;
                if(bright && EYES.add(player.getUUID()))playCue(mc,"eye_glint",player.getEyePosition());
                if(!bright)EYES.remove(player.getUUID());
                if (arm == null) continue;
                var id = player.getUUID();
                seen.add(id);
                if (EXTENDED.add(id)) playCue(mc, "bone_extend", player.position());
                int previous = LAST_TARGET.getOrDefault(id, 0);
                if (arm.targetId()>0 && arm.age()>=8 && previous!=arm.targetId()) {
                    var held=mc.level.getEntity(arm.targetId());
                    if(held!=null)playCue(mc,"palm_close",held.getPosition(0).add(0,held.getBbHeight()*.60,0));
                    LAST_TARGET.put(id,arm.targetId());
                } else if(arm.targetId()<=0)LAST_TARGET.remove(id);
            }
            LAST_TARGET.keySet().removeIf(id -> !seen.contains(id));
            EXTENDED.removeIf(id -> !seen.contains(id));
        }

        private static void playCue(Minecraft mc, String cue, Vec3 at) {
            sound.accept(cue,at);
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public static void prepare(RenderPlayerEvent.Pre event) {
            currentGrabRender = null;
            if (!(event.getEntity() instanceof AbstractClientPlayer player)) return;
            var state = ClientDerivedSkills.susanooArm(player, event.getPartialTick());
            if (state == null) return;
            // The outer matrix contains the camera and the player's world position,
            // but none of the skin's scale, body rotation or crouch pose yet.
            Vec3 origin = renderPosition(player, event.getPartialTick())
                    .add(event.getRenderer().getRenderOffset(player, event.getPartialTick()));
            currentGrabRender = new GrabRender(player, event.getPoseStack(), state,
                    new Matrix4f(event.getPoseStack().last().pose()), origin);
        }

        @SubscribeEvent
        public static void finish(RenderPlayerEvent.Post event) {
            if (currentGrabRender != null && currentGrabRender.stack() == event.getPoseStack()) currentGrabRender = null;
        }

        @SubscribeEvent
        public static void firstPerson(RenderLevelStageEvent event) {
            if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || cameraLayer == null) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null && firstPersonOwner(event.getCamera(), mc.player)) cameraLayer.renderFromCamera(event, mc);
        }
    }

    private static boolean firstPersonOwner(Camera camera, AbstractClientPlayer player) {
        return player == Minecraft.getInstance().player && camera.getEntity() == player && !camera.isDetached();
    }

    private void renderFromCamera(RenderLevelStageEvent event, Minecraft mc) {
        var player = mc.player;
        var camera = event.getCamera();
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        float opacity = ClientDerivedSkills.susanooRibsOpacity(player, partialTick);
        var arm = ClientDerivedSkills.susanooArm(player, partialTick);
        if (opacity <= 0 && arm == null || !player.isAlive() || player.isInvisible() || player.isSpectator() || player.isSleeping()) return;
        if (!(mc.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer)) return;
        Vec3 origin = renderPosition(player, partialTick).add(renderer.getRenderOffset(player, partialTick));
        Vec3 offset = origin.subtract(camera.getPosition());
        var stack = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        stack.pushPose();
        try {
            stack.translate(offset.x, offset.y, offset.z);
            var context = arm == null ? null : new GrabRender(player, stack, arm, new Matrix4f(stack.last().pose()), origin);
            // Same standing basis as LivingEntityRenderer and PlayerRenderer, with the model pivot removed.
            float yaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot);
            float scale = player.getScale() * 0.9375F;
            stack.mulPose(Axis.YP.rotationDegrees(180.0F - yaw));
            stack.scale(-scale, -scale, scale);
            stack.mulPose(ASSET_AXES);
            renderEffect(stack, buffers, context, opacity, partialTick, camera.getLookVector());
            buffers.endBatch(BONES);
            buffers.endBatch(EYE_FLASH);
        } finally {
            stack.popPose();
        }
    }

    @Override
    public void render(PoseStack stack, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                       float walk, float stride, float partialTick, float age, float headYaw, float headPitch) {
        if (firstPersonOwner(Minecraft.getInstance().gameRenderer.getMainCamera(), player)) return;
        float opacity = ClientDerivedSkills.susanooRibsOpacity(player, partialTick);
        var context = currentGrabRender;
        if (context == null || context.player() != player || context.stack() != stack) context = null;
        if (opacity <= 0 && context == null || !player.isAlive() || player.isInvisible()) return;
        if (context != null) currentGrabRender = null;
        stack.pushPose();
        try {
            getParentModel().body.translateAndRotate(stack);
            // Blender uses +X front, +Y left, +Z up. The player model pivots above the feet.
            stack.translate(0, 1.501, 0);
            stack.mulPose(ASSET_AXES);
            renderEffect(stack, buffers, context, opacity, partialTick, null);
        } finally {
            stack.popPose();
        }
        var motion=dev.combatprototype.client.TrialPoseView.motion(player,partialTick);
        if(motion!=null && motion.clip().equals("amaterasu_cover") && motion.seconds()*20>=8
                && motion.seconds()*20<10)drawEyeFlash(stack,buffers,(float)(motion.seconds()*20-8));
    }

    private void renderEffect(PoseStack stack, MultiBufferSource buffers, GrabRender context,
                              float opacity, float partialTick, Vector3f cameraForward) {
        var vertices = buffers.getBuffer(BONES);
        if (context == null) {
            draw(Section.CHEST, stack, vertices, opacity, 0, cameraForward);
            return;
        }
        var arm = context.arm();
        float chest = arm.targetId() > 0 ? opacity * (0.52F + 0.48F * ease(arm.age() / 2)) : Math.max(opacity, arm.opacity());
        draw(Section.CHEST, stack, vertices, chest, 0, cameraForward);
        drawArm(stack, vertices, context, partialTick, cameraForward);
    }

    private void drawArm(PoseStack stack, VertexConsumer vertices, GrabRender context, float partialTick,
                         Vector3f cameraForward) {
        var player = context.player();
        var arm = context.arm();
        float elapsed = arm.age();
        if (elapsed < 2 && arm.retraction()==0) return;
        Entity held = arm.targetId() > 0 ? player.level().getEntity(arm.targetId()) : null;
        Vec3 center = arm.endpoint();
        if (held != null && held.isAlive()) {
            center = renderPosition(held, partialTick).add(0, held.getBbHeight() * 0.60, 0);
        }
        Vec3 delta = center.subtract(context.renderOrigin());
        if (delta.lengthSqr() > 100) delta = delta.normalize().scale(10);

        Matrix4f body = new Matrix4f(context.worldBasis()).invert().mul(stack.last().pose());
        var target = body.invert().transformPosition((float) delta.x, (float) delta.y, (float) delta.z, new Vector3f());
        if (!target.isFinite()) return;
        if (target.x * target.x + target.y * target.y < 0.10F) target.x = 0.5F;

        // With +Y along the fingers and +Z into the palm, the left thumb is on local -X.
        var forward = new Vector3f(target.x, target.y,
                Mth.clamp((target.z - mesh.shoulder().z()) * 0.36F, -0.75F, 0.75F)).normalize();
        var palm = new Vector3f(forward).cross(UP).normalize();
        var across = new Vector3f(forward).cross(palm).normalize();
        Quaternionf handRotation = orientation(across, forward, palm);
        float targetWidth = held == null ? (arm.gripWidth()>0?arm.gripWidth():0.72F) : held.getBbWidth();
        float size = Mth.clamp(targetWidth / 0.76F, 0.88F, 1.32F);
        float sideOffset = Math.max(mesh.grip().z() * size, targetWidth * 0.54F + 0.23F * size);
        Vector3f lockWrist = new Vector3f(target).fma(-mesh.grip().y() * size, forward).fma(-sideOffset, palm);
        float reach = ease((elapsed - 2.0F) / 4.0F) * (1 - ease(arm.retraction()));
        Vector3f wrist = point(mesh.restWrist()).lerp(lockWrist, reach);
        Vector3f shoulder = point(mesh.shoulder());
        Vector3f span = new Vector3f(wrist).sub(shoulder);
        float spanLength = span.length();
        if (spanLength < 0.20F) return;
        span.div(spanLength);
        var pole = new Vector3f(-0.055F, 0.442F, -1);
        pole.fma(-pole.dot(span), span).normalize();
        Vector3f elbow = new Vector3f(shoulder).lerp(wrist, 0.485F)
                .fma(0.355F + 0.054F * Math.min(spanLength, 5) + .13F * (float)Math.sin(Math.PI*reach), pole);
        float compact = Mth.clamp((1.55F - spanLength) / 0.55F, 0, 1);
        elbow.y = Math.max(elbow.y, 0.915F + 0.302F * compact);
        float armAlpha = ease((elapsed + 0.25F) / 2.0F) * ease(arm.opacity());
        segment(Section.UPPER, stack, vertices, shoulder, elbow, UP, mesh.upperLength(), armAlpha, cameraForward);
        segment(Section.FOREARM, stack, vertices, elbow, wrist, new Vector3f(across).negate(), mesh.forearmLength(), armAlpha, cameraForward);
        stack.pushPose();
        try {
            stack.translate(elbow.x, elbow.y, elbow.z);
            draw(Section.ELBOW, stack, vertices, armAlpha, 0, cameraForward);
        } finally {
            stack.popPose();
        }
        stack.pushPose();
        try {
            stack.translate(wrist.x, wrist.y, wrist.z);
            stack.mulPose(handRotation);
            stack.scale(size, size, size);
            float closure = held != null && held.isAlive() ? ease((elapsed - 6.0F) / 2.0F) : 0;
            draw(Section.HAND, stack, vertices, armAlpha, closure, cameraForward);
        } finally {
            stack.popPose();
        }
    }

    /** A brief red glint sits at the real player's eye point only after the hand has secured a target. */
    private void drawEyeFlash(PoseStack stack, MultiBufferSource buffers, float age) {
        float flash = (.82f+.18f*ease(age/.3f));
        if (flash <= .005F) return;
        stack.pushPose();
        try {
            getParentModel().head.translateAndRotate(stack);
            var center = new Vector3f(-.126F, -.248F, -.421F);
            var right = new Vector3f(1, 0, 0);
            var up = new Vector3f(0, -1, 0);
            var out = buffers.getBuffer(EYE_FLASH);
            eyeQuad(out, stack.last(), center, right, up, .084F, .023F, 0xFF133A, Math.round(205 * flash));
            center.z -= .003F;
            eyeQuad(out, stack.last(), center, right, up, .043F, .014F, 0xFFB4D5, Math.round(250 * flash));
        } finally {
            stack.popPose();
        }
    }

    private static void eyeQuad(VertexConsumer out, PoseStack.Pose pose, Vector3f center, Vector3f right,
                                Vector3f up, float halfWidth, float halfHeight, int rgb, int alpha) {
        Vector3f a = new Vector3f(center).fma(-halfWidth, right).fma(-halfHeight, up);
        Vector3f b = new Vector3f(center).fma(halfWidth, right).fma(-halfHeight, up);
        Vector3f c = new Vector3f(center).fma(halfWidth, right).fma(halfHeight, up);
        Vector3f d = new Vector3f(center).fma(-halfWidth, right).fma(halfHeight, up);
        eyeVertex(out, pose, a, rgb, alpha); eyeVertex(out, pose, b, rgb, alpha);
        eyeVertex(out, pose, c, rgb, alpha); eyeVertex(out, pose, d, rgb, alpha);
    }

    private static void eyeVertex(VertexConsumer out, PoseStack.Pose pose, Vector3f point, int rgb, int alpha) {
        Vector3f world = pose.pose().transformPosition(point, new Vector3f());
        Vector3f normal = pose.transformNormal(0, 1, 0, new Vector3f());
        out.addVertex(world.x, world.y, world.z).setColor((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, alpha)
                .setUv(.5F, .5F).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT)
                .setNormal(normal.x, normal.y, normal.z);
    }

    private void segment(Section section, PoseStack stack, VertexConsumer vertices, Vector3f start, Vector3f end,
                         Vector3f roll, float reference, float opacity, Vector3f cameraForward) {
        Vector3f axis = new Vector3f(end).sub(start);
        float distance = axis.length();
        if (distance < 0.001F) return;
        axis.div(distance);
        Vector3f normal = new Vector3f(roll).fma(-roll.dot(axis), axis);
        if (normal.lengthSquared() < 0.001F) {
            normal.set(0, 1, 0).fma(-axis.y, axis);
            if (normal.lengthSquared() < 0.001F) normal.set(1, 0, 0).fma(-axis.x, axis);
        }
        normal.normalize();
        Vector3f cross = new Vector3f(axis).cross(normal).normalize();
        stack.pushPose();
        try {
            stack.translate(start.x, start.y, start.z);
            stack.mulPose(orientation(cross, axis, normal));
            stack.scale(1, distance / reference, 1);
            draw(section, stack, vertices, opacity, 0, cameraForward);
        } finally {
            stack.popPose();
        }
    }

    private void draw(Section section, PoseStack stack, VertexConsumer out, float opacity, float closure, Vector3f cameraForward) {
        if (opacity <= 0) return;
        var pose = stack.last();
        var point = new Vector3f();
        var normal = new Vector3f();
        float alpha = opacity * (section == Section.CHEST ? 0.53F : 0.71F);
        for (var piece : mesh.pieces()) {
            if (piece.section() != section) continue;
            int color = COLORS[piece.tone()];
            float[][] shapes = piece.shapes();
            int sample = shapes.length == 1 ? 0 : Math.min(1, (int) (closure * 2));
            float mix = shapes.length == 1 ? 0 : closure * 2 - sample;
            float[] first = shapes[sample];
            float[] second = shapes.length == 1 ? first : shapes[sample + 1];
            int[] triangles = piece.triangles();
            for (int i = 0; i < triangles.length; i += 3) {
                // Vanilla's translucent entity buffer is a quad buffer.
                for (int corner = 0; corner < 4; corner++) {
                    int v = triangles[i + Math.min(corner, 2)] * 6;
                    vertex(out, pose, point, normal, first, second, v, mix, color, alpha, cameraForward);
                }
            }
        }
    }

    private static void vertex(VertexConsumer out, PoseStack.Pose pose, Vector3f point, Vector3f normal,
                               float[] a, float[] b, int i, float mix, int color, float alpha, Vector3f cameraForward) {
        pose.pose().transformPosition(Mth.lerp(mix, a[i], b[i]), Mth.lerp(mix, a[i + 1], b[i + 1]),
                Mth.lerp(mix, a[i + 2], b[i + 2]), point);
        pose.transformNormal(Mth.lerp(mix, a[i + 3], b[i + 3]), Mth.lerp(mix, a[i + 4], b[i + 4]),
                Mth.lerp(mix, a[i + 5], b[i + 5]), normal);
        float directional = Math.max(0, normal.y * 0.78F + normal.x * 0.34F + normal.z * 0.38F);
        float rim = 1 - Math.min(1, Math.abs(point.dot(normal)) / Math.max(0.001F, point.length()));
        float shade = 0.78F + 0.23F * directional + 0.16F * rim * rim;
        int r = Math.min(255, Math.round(((color >> 16) & 255) * shade));
        int g = Math.min(255, Math.round(((color >> 8) & 255) * shade));
        int b1 = Math.min(255, Math.round((color & 255) * shade));
        // World-space vertices near the caster's eye fade before they reach the camera plane.
        if (cameraForward != null) alpha *= ease((point.dot(cameraForward) - 0.20F) / 0.55F);
        out.addVertex(point.x, point.y, point.z).setColor(r, g, b1, Math.round(255 * alpha))
                .setUv(0.5F, 0.5F).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT)
                .setNormal(normal.x, normal.y, normal.z);
    }

    private static Vector3f point(SusanooMesh.Point point) {
        return new Vector3f(point.x(), point.y(), point.z());
    }

    private static Quaternionf orientation(Vector3f x, Vector3f y, Vector3f z) {
        return new Matrix3f().setColumn(0, x).setColumn(1, y).setColumn(2, z).getNormalizedRotation(new Quaternionf());
    }

    private static float ease(float value) {
        float t = Mth.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private static Vec3 renderPosition(Entity entity, float partial) {
        return new Vec3(Mth.lerp((double) partial, entity.xOld, entity.getX()),
                Mth.lerp((double) partial, entity.yOld, entity.getY()),
                Mth.lerp((double) partial, entity.zOld, entity.getZ()));
    }
}
