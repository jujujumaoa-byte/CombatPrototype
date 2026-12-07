package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.combatprototype.client.DimensionCutOrbit;
import dev.combatprototype.network.DimensionCutStatePayload;
import dev.combatprototype.visuals.VisualsMod;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector2f;
import org.joml.Vector4f;

/** Depth-tested, caster-relative space cuts for the two Dimension Cut branches. */
@EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT)
public final class DimensionCutMeshRenderer {
    private static final RenderType CORE_TYPE = RenderType.create("combatprototype_dc_razor_core",
            DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.TRIANGLES, 131072, false, false,
            RenderType.CompositeState.builder().setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                    .setTransparencyState(new RenderStateShard.TransparencyStateShard("dc_prod_core_depth", () -> {
                        RenderSystem.enableBlend();
                        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA, GlStateManager.SourceFactor.ONE,
                                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
                        RenderSystem.enableDepthTest();
                        RenderSystem.depthFunc(GL11.GL_LEQUAL);
                    }, () -> {
                        RenderSystem.disableBlend();
                        RenderSystem.defaultBlendFunc();
                    }))
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    .setCullState(RenderStateShard.NO_CULL).setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .createCompositeState(false));

    private static final RenderType HALO_TYPE = RenderType.create("combatprototype_dc_luminous_halo",
            DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.TRIANGLES, 131072, false, false,
            RenderType.CompositeState.builder().setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                    .setTransparencyState(new RenderStateShard.TransparencyStateShard("dc_prod_additive_halo_depth", () -> {
                        RenderSystem.enableBlend();
                        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                                GlStateManager.DestFactor.ONE, GlStateManager.SourceFactor.ONE,
                                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
                        RenderSystem.enableDepthTest();
                        RenderSystem.depthFunc(GL11.GL_LEQUAL);
                    }, () -> {
                        RenderSystem.disableBlend();
                        RenderSystem.defaultBlendFunc();
                    }))
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    .setCullState(RenderStateShard.NO_CULL).setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .createCompositeState(false));

    private static MultiBufferSource.BufferSource buffers;
    public static long perfectTriangles, normalTriangles, sparkTriangles;


    private static final double[] NORM_INC = {-46, 38, 64, -28};
    private static final double[] NORM_HEAD = {22, 30, 18, 34};
    private static final double[] NORM_LEN = {9.6, 10.4, 9.2, 10.0};

    private enum Size {
        MAIN(36, .94, 1.16, 1.10, 0.24, 0.0016, 1),
        MID(18, .76, .90, 1.10, 0.153, 0.011, 0.68),
        SHORT(10, .55, .68, .85, 0.075, 0.021, 0.52);

        final int scarSegments;
        final double sweep, hold, settle, peakWidth, bow, scarStrength;

        Size(int scarSegments, double sweep, double hold, double settle,
             double peakWidth, double bow, double scarStrength) {
            this.scarSegments = scarSegments;
            this.sweep = sweep;
            this.hold = hold;
            this.settle = settle;
            this.peakWidth = peakWidth;
            this.bow = bow;
            this.scarStrength = scarStrength;
        }
    }

    private record Cleave(double born, Size size, Vec3 offset, Vec3 along, Vec3 across,
                          double length, double peakWidth) {}

    // Tick, span, lateral offset, height, depth, travel angle, turn into depth.
    // Angles and offsets are authored against the orbit at each cue, then fixed in the cast's world space.
    private static final Cleave[] CLEAVES = {
            cue(16.0, Size.MAIN, 52,  0.05, 1.68,  1.15, -14,   8),
            cue(25.9, Size.MID,  7.1, 0.74, 0.90,  1.75, 160, -20),
            cue(31.4, Size.SHORT,2.0,-0.78, 1.93, -0.25, -59,  26),
            cue(35.8, Size.MID,  6.2,-1.02, 0.32,  0.65,   5,  31),

            // First crossing from high background to the floor.
            cue(40.0, Size.MAIN, 48, -0.50, 1.72,  2.35,  24, -19),
            cue(41.0, Size.SHORT,1.6, 0.70, 0.58, -1.15, 118, -32),
            cue(42.1, Size.MID,  7.2, 0.80, 0.38,  1.40, 175,  29),
            cue(43.4, Size.SHORT,1.9,-1.16, 1.42,  0.75, -78,  16),
            cue(46.2, Size.MID,  6.8,-1.15, 1.82,  2.70, -27, -27),
            cue(47.3, Size.SHORT,2.3, 1.22, 1.23,  0.80, 139,  23),
            cue(49.6, Size.SHORT,1.6,-0.67, 1.32, -1.10,  55, -34),

            // A low sweep followed by flanking strikes and a near-lens cut.
            cue(52.0, Size.MAIN, 48,  0.25, 0.44,  0.65, 181, -15),
            cue(53.0, Size.SHORT,1.6,-0.75, 1.73, -0.60, -49, -25),
            cue(54.1, Size.MID,  8.3, 0.85, 1.72,  3.20,  29,  15),
            cue(55.2, Size.SHORT,1.8, 0.78, 0.36, -0.60, 167, -39),
            cue(58.3, Size.MID,  6.9,-0.92, 1.17,  1.75, 129,  29),
            cue(59.3, Size.SHORT,1.9, 1.55, 1.48,  1.60, -72, -24),
            cue(60.4, Size.MAIN, 55,  0.65, 1.55, -1.66,  48, -12),
            cue(61.5, Size.MID,  6.4, 0.63, 0.38,  0.20,  -7, -28),
            cue(62.6, Size.SHORT,1.7,-0.74, 1.33, -1.05, 146,  30),

            // Back through the stage at three depths, across the orbit-to-dolly handoff.
            cue(65.2, Size.MID,  8.4, 1.02, 1.72,  3.15, 154, -25),
            cue(67.2, Size.MID,  6.5,-1.03, 0.68,  0.85, -17,  32),
            cue(68.2, Size.SHORT,1.4, 0.91, 0.95, -0.65,  71, -17),
            cue(70.7, Size.MAIN, 52,  0.65, 2.04,  2.80, -23, -12),
            cue(71.7, Size.SHORT,2.2,-1.26, 0.89,  1.45, 133,  32),
            cue(73.0, Size.MID,  7.3, 0.78, 1.25,  1.05,  39, -25),
            cue(76.0, Size.SHORT,1.7,-0.83, 0.29, -0.25, 175,  48),
            cue(77.1, Size.MID,  8.2,-1.48, 1.74,  3.30, -34, -18),
            cue(79.6, Size.SHORT,1.7, 0.91, 0.64, -0.42, 147,  31),

            // Final compression before the last long cut. Leave the face readable during the dolly.
            cue(81.3, Size.MAIN, 49, -0.44, 0.83, -0.70, 168,   8),
            cue(82.3, Size.SHORT,1.5, 1.26, 1.90,  0.95, -65,  27),
            cue(83.3, Size.MID,  6.8, 0.83, 0.94,  1.85,  26, -19),
            cue(84.4, Size.SHORT,1.8,-0.57, 1.42, -0.46, 126, -24),
            cue(85.7, Size.MID,  7.0, 0.91, 1.52,  2.75, -34,  26),
            cue(87.2, Size.MID,  6.6,-0.97, 0.35,  1.75,   4,  30),
            cue(88.3, Size.SHORT,1.7, 0.80, 1.37, -0.22,  70, -24),
            cue(89.3, Size.SHORT,2.1,-0.98, 1.78,  1.65, -36,  20),
            cue(90.1, Size.MAIN, 49, -0.24, 1.35,  2.25, -12,   8),
            cue(91.5, Size.SHORT,1.6, 0.68, 0.56,  0.85, 146, -39),
            cue(97.0, Size.MAIN, 54,  0.22, 1.09,  1.15, 165,   5)
    };
    private static final Cleave FINALE = CLEAVES[CLEAVES.length - 1];

    private static Cleave cue(double born, Size size, double length, double lateral, double height,
                              double depth, double angle, double lean) {
        var shot = DimensionCutOrbit.sample(0, 0, 0, 0, born, DimensionCutVisualPolicy.PERFECT_TICKS);
        double yaw = Math.toRadians(shot.yaw());
        Vec3 forward = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
        Vec3 right = new Vec3(-forward.z, 0, forward.x);
        double travel = Math.toRadians(angle), turn = Math.toRadians(lean);
        Vec3 horizontal = right.scale(Math.cos(turn)).add(forward.scale(Math.sin(turn)));
        Vec3 along = horizontal.scale(Math.cos(travel)).add(0, Math.sin(travel), 0);
        Vec3 offset = right.scale(lateral).add(0, height, 0).add(forward.scale(depth));
        double width = size.peakWidth * (depth < 0 ? 1.32 : 1);
        return new Cleave(DimensionCutVisualPolicy.strikeTick(born), size, offset, along,
                along.cross(forward).normalize(), length, width);
    }

    private record Spine(Vec3 center, Vec3 along, Vec3 fixedAcross, double length, double bow) {
        Vec3 at(double t) {
            return spinePoint(center, along, fixedAcross, length, bow, t);
        }

        Vec3 facing(Vec3 point) {
            Vec3 across = along.cross(point).normalize();
            if (across.lengthSqr() < 1e-8) return fixedAcross;
            return across.dot(fixedAcross) < 0 ? across.scale(-1) : across;
        }
    }

    private static Spine spine(Cleave cut, Vec3 origin, float castYaw) {
        return new Spine(origin.add(cut.offset.yRot(castYaw)), cut.along.yRot(castYaw),
                cut.across.yRot(castYaw), cut.length, cut.size.bow);
    }

    private static double sweepHead(Cleave cut, double age) {
        double progress = Math.clamp(age / cut.size.sweep, 0, 1);
        if (cut.size == Size.MAIN) {
            // Traverse the visible middle of the long span before extending both tips off screen.
            double x = 2 * progress - 1;
            double x2 = x * x;
            return .5 + .5 * x * (.32 + .68 * x2 * x2);
        }
        return 0.14 + 0.86 * progress * (1.4 - 0.4 * progress);
    }

    record CameraImpulse(double side, double lift, float yaw, float pitch, float roll) {}

    static CameraImpulse cameraImpulse(double tick, float castYaw, Vec3 cameraRight) {
        double impactStart = DimensionCutVisualPolicy.strikeTick(48);
        if (tick < impactStart || tick >= FINALE.born) return null;
        double side = 0, lift = 0;
        for (Cleave cut : CLEAVES) {
            if (cut.born >= tick) break;
            if (cut.born < impactStart) continue;
            double span = switch (cut.size) { case MAIN -> 3.5; case MID -> 2.5; case SHORT -> 1.7; };
            double phase = (tick - cut.born) / span;
            if (phase >= 1) continue;
            double power = switch (cut.size) {
                case MAIN -> cut.born == DimensionCutVisualPolicy.strikeTick(60.4)
                        || cut.born == DimensionCutVisualPolicy.strikeTick(81.3) ? 1.65 : 1.0;
                case MID -> 0.45;
                case SHORT -> 0.22;
            };
            double impulse = power * 2.1 * Math.sin(Math.TAU * 1.12 * phase) * (1 - phase) * (1 - phase);
            Vec3 travel = cut.along.yRot(castYaw);
            side -= travel.y * impulse;
            lift += travel.dot(cameraRight) * impulse;
        }
        double magnitude = Math.hypot(side, lift);
        if (magnitude < 1e-4) return null;
        if (magnitude > 1.7) {
            side *= 1.7 / magnitude;
            lift *= 1.7 / magnitude;
        }
        return new CameraImpulse(side * .027, lift * .026, (float) (side * .46),
                (float) (-lift * .55), (float) (side * .24));
    }

    static int completedPerfectCuts(double tick) {
        int completed = 0;
        for (Cleave cut : CLEAVES) {
            if (tick >= cut.born + cut.size.sweep) completed++;
        }
        return completed;
    }

    static int perfectCutCount() {
        return CLEAVES.length;
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var view = DimensionCutVisualListener.display(partial);
        if (view == null || view.sample().effect() == null) return;
        var effect = VisualAssets.dimensionCutMeshes.get(view.sample().effect());
        if (effect == null) return;
        double tick = view.sample().effectTick();
        boolean isPerfect = view.data().branch() == DimensionCutStatePayload.PERFECT;
        if (tick <= 0 || !isPerfect && tick >= 14) return;

        if (buffers == null) buffers = MultiBufferSource.immediate(new ByteBufferBuilder(131072));
        var stack = event.getPoseStack();
        var camera = event.getCamera().getPosition();
        Vec3 origin = view.data().origin();

        stack.pushPose();
        try {
            if (isPerfect) {
                // AFTER_PARTICLES already carries the camera rotation in RenderSystem's model-view.
                float castYaw = (float) Math.toRadians(-view.data().yaw());
                var instance = view.data().instanceId();
                if (tick >= FINALE.born + FINALE.size.sweep && DimensionCutFracture.needsLayout(instance)) {
                    var projection = new Matrix4f(event.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix());
                    DimensionCutFracture.remember(instance, projectCleaves(projection, origin.subtract(camera), castYaw));
                }
                // Old cuts narrow during the held pose, then retire with the authoritative session.
                perfectTriangles += renderSpatialCleaves(stack, buffers.getBuffer(CORE_TYPE),
                        origin.subtract(camera), castYaw, tick);
                buffers.endBatch();
            } else {
                // AFTER_PARTICLES already supplies the model-view transform for both branches.
                double yaw = Math.toRadians(-view.data().yaw());
                renderNormalPass(stack, buffers.getBuffer(HALO_TYPE), origin, camera, yaw, tick, true);
                buffers.endBatch();
                VertexConsumer core = buffers.getBuffer(CORE_TYPE);
                normalTriangles += renderNormalPass(stack, core, origin, camera, yaw, tick, false);
                sparkTriangles += renderNormalSparks(stack, core, origin, camera, yaw, tick);
                buffers.endBatch();
            }
        } finally {
            stack.popPose();
        }
    }

    private static int renderSpatialCleaves(PoseStack stack, VertexConsumer out, Vec3 origin, float castYaw,
                                            double tick) {
        int triangles = 0;
        for (Cleave cut : CLEAVES) {
            double age = tick - cut.born;
            if (age <= 0) break;

            Spine spine = spine(cut, origin, castYaw);
            double head = sweepHead(cut, age);
            int segments = cut.size.scarSegments;
            double quiet = smooth((tick - 72) / 10.0);
            double scarStrength = cut.size.scarStrength * (1 - .80 * quiet);
            for (int s = 0; s < segments; s++) {
                double t0 = head * s / segments;
                double t1 = head * (s + 1) / segments;
                Vec3 p0 = spine.at(t0);
                Vec3 p1 = spine.at(t1);
                Vec3 across = spine.facing(p0.add(p1));
                double taper0 = edgeTaper(t0, head);
                double taper1 = edgeTaper(t1, head);
                double width0 = taper0 * Math.clamp(p0.length() / 4.0, 0.14, 1.55);
                double width1 = taper1 * Math.clamp(p1.length() / 4.0, 0.14, 1.55);
                float dark0 = (float) (taper0 * 0.42 * scarStrength);
                float dark1 = (float) (taper1 * 0.42 * scarStrength);
                // The incision holds its shape with a thin, fractured lip on one side.
                double tearWidth = .018 * (1 - .58 * quiet);
                cleaveBand(stack, out, p0, p1, across, -tearWidth * width0, -tearWidth * width1,
                        0.024f, 0.029f, 0.039f, dark0, dark1, 0);
                cleaveBand(stack, out, p0, p1, across, tearWidth * 0.55 * width0, tearWidth * 0.55 * width1,
                        0.033f, 0.040f, 0.050f, dark0, dark1, 0);

                float edge0 = scarLip(t0, taper0 * scarStrength);
                float edge1 = scarLip(t1, taper1 * scarStrength);
                cleaveBand(stack, out, p0, p1, across, 0.016 * width0, 0.016 * width1,
                        0.90f, 0.93f, 0.97f, edge0, edge1, 0.35f);
                cleaveBand(stack, out, p0, p1, across, -0.003 * width0, -0.003 * width1,
                        0.87f, 0.9f, 0.94f, edge0 * 0.78f, edge1 * 0.78f, 0);
                triangles += 8;
            }
        }
        return triangles;
    }

    /** Drawn immediately after grading, with the restored main world depth buffer. */
    static void renderWhiteStrike(RenderLevelStageEvent event, DimensionCutVisualListener.Display view) {
        if (!VisualAssets.dimensionCutMeshes.containsKey(view.sample().effect())) return;
        double tick = view.sample().effectTick();
        if (tick <= CLEAVES[0].born || tick >= DimensionCutVisualPolicy.STILL_START) return;

        var stack = new PoseStack();
        stack.mulPose(event.getModelViewMatrix());
        Vec3 origin = view.data().origin().subtract(event.getCamera().getPosition());
        float castYaw = (float) Math.toRadians(-view.data().yaw());
        if (buffers == null) buffers = MultiBufferSource.immediate(new ByteBufferBuilder(131072));
        VertexConsumer out = null;
        for (Cleave cut : CLEAVES) {
            double age = tick - cut.born;
            if (age <= 0) break;
            boolean finale = cut == FINALE;
            double hold = finale ? 1.12 : cut.size.hold;
            double settle = finale ? .88 : cut.size.settle;
            double crest = smooth(age / 0.20) * (1 - smooth((age - hold) / settle));
            if (crest <= 0.005) continue;
            if (out == null) out = buffers.getBuffer(CORE_TYPE);
            renderCutFace(stack, out, spine(cut, origin, castYaw), sweepHead(cut, age),
                    crest, finale ? 0.33 : cut.peakWidth, cut.size.scarSegments * 2);
        }
        if (out != null) buffers.endBatch();
    }

    private static void renderCutFace(PoseStack stack, VertexConsumer out, Spine spine,
                                      double head, double crest, double peakWidth, int segments) {
        StrikePoint previous = strikePoint(spine, 0, head, crest, peakWidth);
        for (int i = 1; i <= segments; i++) {
            double t = head * i / segments;
            StrikePoint point = strikePoint(spine, t, head, crest, peakWidth);
            strikeStrip(stack, out, previous, point, -0.23, -0.11, 0.91f, 0.96f, 1, 0, 0.96f);
            strikeStrip(stack, out, previous, point, -0.11, 0.18, 1, 1, 1, 1, 1);
            strikeStrip(stack, out, previous, point, 0.18, 0.70, 0.89f, 0.94f, 1, 0.97f, 0.74f);
            strikeStrip(stack, out, previous, point, 0.70, 1, 0.86f, 0.92f, 1, 0.74f, 0);
            previous = point;
        }
        perfectTriangles += segments * 8L;
    }

    private record StrikePoint(Vec3 center, Vec3 span, float opacity) {
        Vec3 at(double offset) { return center.add(span.scale(offset)); }
    }

    private static StrikePoint strikePoint(Spine spine, double t, double head, double crest, double peakWidth) {
        Vec3 point = spine.at(t);
        double distance = point.length();
        double taper = smooth(t / 0.09) * smooth((head - t) / 0.057);
        double wake = 0.39 + 0.61 * Math.exp(-Math.pow((t - head + 0.43) / 0.17, 2));
        double edge = 0.90 + 0.10 * Math.sin(38 * t + 0.40 * Math.sin(85 * t));
        double width = Math.min(peakWidth * (0.18 + 0.82 * crest) * wake * edge, distance * 0.125) * taper;
        float opacity = (float) (crest * taper);
        return new StrikePoint(point, spine.facing(point).scale(width), opacity);
    }

    private static void strikeStrip(PoseStack stack, VertexConsumer out, StrikePoint a, StrikePoint b,
                                    double from, double to, float r, float g, float blue, float near, float far) {
        Vec3 a0 = a.at(from), a1 = a.at(to), b0 = b.at(from), b1 = b.at(to);
        emitTri(stack, out, a0, a1, b1, r, g, blue, a.opacity * near, a.opacity * far, b.opacity * far);
        emitTri(stack, out, a0, b1, b0, r, g, blue, a.opacity * near, b.opacity * far, b.opacity * near);
    }

    private static double edgeTaper(double t, double head) {
        return smooth(t / 0.115) * smooth((head - t) / 0.065);
    }

    private static List<DimensionCutSliceLayout.Cut> projectCleaves(Matrix4f projection, Vec3 origin, float castYaw) {
        List<DimensionCutSliceLayout.Cut> cuts = new ArrayList<>();
        // Establish the long boundaries before the local cuts subdivide individual cells.
        for (Size size : Size.values()) {
            for (Cleave cut : CLEAVES) {
                if (cut.size != size) continue;
                Spine spine = spine(cut, origin, castYaw);
                double margin = size == Size.MAIN ? .46 : .04;
                Vector3f a = uvPoint(projection, spine.at(margin));
                Vector3f b = uvPoint(projection, spine.at(1 - margin));
                if (size != Size.MAIN && (a.z <= .05 || b.z <= .05)) continue;
                Vector3f line = new Vector3f(a).cross(b);
                float length = (float) Math.hypot(line.x, line.y);
                if (length < 1e-4f) continue;
                line.div(length);
                cuts.add(size == Size.MAIN ? new DimensionCutSliceLayout.Cut(line, null, null)
                        : new DimensionCutSliceLayout.Cut(line,
                                new Vector2f(a.x / a.z, a.y / a.z), new Vector2f(b.x / b.z, b.y / b.z)));
            }
        }
        return cuts;
    }

    private static Vector3f uvPoint(Matrix4f projection, Vec3 p) {
        var clip = projection.transform(new Vector4f((float) p.x, (float) p.y, (float) p.z, 1));
        return new Vector3f((clip.x + clip.w) * 0.5f, (clip.y + clip.w) * 0.5f, clip.w);
    }

    private static float scarLip(double t, double taper) {
        double texture = 0.72 + 0.28 * Math.sin(169 * t + 0.6 * Math.sin(373 * t));
        return (float) (taper * (0.35 + 0.37 * texture));
    }

    private static void cleaveBand(PoseStack stack, VertexConsumer out, Vec3 p0, Vec3 p1, Vec3 across,
                                   double width0, double width1, float r, float g, float b, float a0, float a1,
                                   float rimOpacity) {
        Vec3 rim0 = p0.add(across.scale(width0));
        Vec3 rim1 = p1.add(across.scale(width1));
        emitTri(stack, out, p0, rim0, rim1, r, g, b, a0, a0 * rimOpacity, a1 * rimOpacity);
        emitTri(stack, out, p0, rim1, p1, r, g, b, a0, a1 * rimOpacity, a1);
    }

    private static int renderNormalPass(PoseStack stack, VertexConsumer out, Vec3 origin, Vec3 camera,
                                        double yawRad, double tick, boolean haloPass) {
        int triangles = 0;
        Vec3 right = new Vec3(Math.cos(yawRad), 0, Math.sin(yawRad));
        Vec3 forward = new Vec3(-Math.sin(yawRad), 0, Math.cos(yawRad));
        Vec3 up = new Vec3(0, 1, 0);

        for (int i = 0; i < 1; i++) {
            double born = 0;
            if (tick <= born || tick >= 13.5) continue;
            double age = tick - born;
            double reveal = smooth(age / 0.95);
            double fade = 1.0 - smooth((tick - 8.5) / 4.8);
            if (fade <= 0.01) continue;
            double pinch = 0.30 + 0.70 * fade;
            float alpha = (float) (0.94 * reveal * fade);

            double inc = Math.toRadians(NORM_INC[i]);
            double head = Math.toRadians(NORM_HEAD[i] - 25.0);
            Vec3 horiz = right.scale(Math.cos(head)).add(forward.scale(Math.sin(head))).normalize();
            Vec3 along = horiz.scale(Math.cos(inc)).add(up.scale(Math.sin(inc))).normalize();
            Vec3 across = along.cross(forward).normalize();
            Vec3 center = origin.add(right.scale(i % 2 == 0 ? -0.22 : 0.26))
                    .add(0, 1.08 + i * 0.14, 0)
                    .add(forward.scale(1.25 + i * 0.45));

            triangles += drawRibbon(stack, out, center, along, across, NORM_LEN[i], 0.014 * pinch, 0.006,
                    reveal, alpha, camera, haloPass);
        }
        return triangles;
    }

    private static int renderNormalSparks(PoseStack stack, VertexConsumer out, Vec3 origin, Vec3 camera,
                                          double yawRad, double tick) {
        if (tick < 1.0 || tick >= 8.0) return 0;
        int budget = Math.min(2, VisualConfig.PARTICLE_BUDGET.get()/12);
        if (budget <= 0) return 0;
        float alpha = (float) ((1.0 - smooth((tick - 5.5) / 2.5)) * 0.90);
        if (alpha <= 0.02f) return 0;
        Vec3 forward = new Vec3(-Math.sin(yawRad), 0, Math.cos(yawRad));
        Vec3 right = new Vec3(Math.cos(yawRad), 0, Math.sin(yawRad));
        int tris = 0;
        for (int i = 0; i < budget; i++) {
            double angle = i * 1.047 + tick * 0.18;
            Vec3 pos = origin.add(forward.scale(1.4 + (i % 3) * 0.35))
                    .add(right.scale(Math.cos(angle) * 0.42))
                    .add(0, 1.15 + Math.sin(angle) * 0.32, 0)
                    .subtract(camera);
            Vec3 dir = new Vec3(Math.cos(angle), Math.sin(angle), 0).scale(0.16);
            Vec3 ortho = new Vec3(-Math.sin(angle), Math.cos(angle), 0).scale(0.018);
            vtx(stack, out, pos.subtract(dir), 0.78f, 0.94f, 1.0f, 0f);
            vtx(stack, out, pos.add(ortho), 0.94f, 0.98f, 1.0f, alpha);
            vtx(stack, out, pos.add(dir), 0.78f, 0.94f, 1.0f, 0f);
            vtx(stack, out, pos.subtract(dir), 0.78f, 0.94f, 1.0f, 0f);
            vtx(stack, out, pos.add(dir), 0.78f, 0.94f, 1.0f, 0f);
            vtx(stack, out, pos.subtract(ortho), 0.94f, 0.98f, 1.0f, alpha);
            tris += 2;
        }
        return tris;
    }

    private static int drawRibbon(PoseStack stack, VertexConsumer out, Vec3 center, Vec3 along, Vec3 across,
                                  double length, double baseWidth, double bow, double reveal, float alpha,
                                  Vec3 camera, boolean haloPass) {
        if (alpha <= 0.005f || reveal <= 0.005) return 0;
        int segs = 24;
        double from = 0.5 - reveal * 0.5;
        float r = haloPass ? 0.42f : 0.86f;
        float g = haloPass ? 0.76f : 0.96f;
        float b = 1.0f;
        double widthMult = haloPass ? 2.6 : 1.0;
        float centerA = haloPass ? Math.min(1f, alpha * 0.36f) : Math.min(1f, alpha * 0.98f);
        float edgeA = haloPass ? 0f : Math.min(1f, alpha * 0.82f);

        int tris = 0;
        for (int s = 0; s < segs; s++) {
            double u0 = s / (double) segs, u1 = (s + 1) / (double) segs;
            double t0 = from + reveal * u0, t1 = from + reveal * u1;
            Vec3 p0 = spinePoint(center, along, across, length, bow, t0);
            Vec3 p1 = spinePoint(center, along, across, length, bow, t1);
            double w0 = halfWidthAt(p0, camera, baseWidth * widthMult, u0);
            double w1 = halfWidthAt(p1, camera, baseWidth * widthMult, u1);

            Vec3 c0 = p0.subtract(camera), c1 = p1.subtract(camera);
            Vec3 top0 = c0.add(across.scale(w0)), bot0 = c0.subtract(across.scale(w0));
            Vec3 top1 = c1.add(across.scale(w1)), bot1 = c1.subtract(across.scale(w1));

            // Upper half-ribbon (center spine -> top edge)
            vtx(stack, out, c0, r, g, b, u0 <= 0.001 ? 0f : centerA);
            vtx(stack, out, top0, r, g, b, edgeA);
            vtx(stack, out, top1, r, g, b, edgeA);
            vtx(stack, out, c0, r, g, b, u0 <= 0.001 ? 0f : centerA);
            vtx(stack, out, top1, r, g, b, edgeA);
            vtx(stack, out, c1, r, g, b, u1 >= 0.999 ? 0f : centerA);

            // Lower half-ribbon (center spine -> bottom edge)
            vtx(stack, out, c0, r, g, b, u0 <= 0.001 ? 0f : centerA);
            vtx(stack, out, c1, r, g, b, u1 >= 0.999 ? 0f : centerA);
            vtx(stack, out, bot1, r, g, b, edgeA);
            vtx(stack, out, c0, r, g, b, u0 <= 0.001 ? 0f : centerA);
            vtx(stack, out, bot1, r, g, b, edgeA);
            vtx(stack, out, bot0, r, g, b, edgeA);
            tris += 4;
        }
        return tris;
    }

    private static Vec3 spinePoint(Vec3 center, Vec3 along, Vec3 across, double length, double bow, double t) {
        return center.add(along.scale((t - 0.5) * length))
                .add(across.scale(length * bow * (4.0 * t * (1.0 - t) - 1.0)));
    }

    private static double halfWidthAt(Vec3 worldPos, Vec3 camera, double baseWidth, double u) {
        if (u <= 0 || u >= 1) return 0;
        double taper = Math.pow(Math.sin(Math.PI * u), 0.75);
        double camDist = worldPos.distanceTo(camera);
        double distComp = Math.pow(Math.clamp(camDist / 4.5, 0.16, 1.85), 0.85);
        return baseWidth * taper * distComp;
    }

    private static void emitTri(PoseStack stack, VertexConsumer out, Vec3 a, Vec3 b, Vec3 c,
                                float r, float g, float bl, float aA, float aB, float aC) {
        vtx(stack, out, a, r, g, bl, aA);
        vtx(stack, out, b, r, g, bl, aB);
        vtx(stack, out, c, r, g, bl, aC);
    }

    private static void vtx(PoseStack stack, VertexConsumer out, Vec3 p, float r, float g, float b, float a) {
        out.addVertex(stack.last().pose(), (float) p.x, (float) p.y, (float) p.z()).setColor(r, g, b, a);
    }

    private static double smooth(double x) {
        double c = Math.clamp(x, 0.0, 1.0);
        return c * c * (3.0 - 2.0 * c);
    }

    private DimensionCutMeshRenderer() {}
}
