package dev.combatprototype.visuals.amaterasu;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.combatprototype.visuals.amaterasu.AmaterasuEffects.Scene;
import dev.combatprototype.visuals.client.VisualConfig;
import java.util.Collection;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3f;

final class AmaterasuFlames {
    private static final RenderType VEIN = layer("charge_vein");
    private static final RenderType WRAP = layer("body_wrap_strip");
    private static final RenderType CORE = layer("tongue_core_sheet");
    private static final RenderType RIM = layer("tongue_rim_sheet");
    private static final RenderType COLLAPSE = layer("impact_collapse_ring");
    private static final RenderType EMBER = layer("ember_wisp_sheet");
    private static final MultiBufferSource.BufferSource BUFFERS = MultiBufferSource.immediate(new ByteBufferBuilder(4096));
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final double CIRCLE = Math.PI * 2;
    private static final int TONGUES = 8;
    private static final int WRAP_SIDES = 12;
    private static final UV SINGLE = new UV(0, 0, 1, 1);

    private record UV(float u0, float v0, float u1, float v1) {}

    private static RenderType layer(String name) {
        return RenderType.entityTranslucentEmissive(ResourceLocation.fromNamespaceAndPath(AmaterasuEffects.ASSETS,
                "textures/effect/fx_amaterasu_" + name + ".png"), false);
    }

    static void draw(RenderLevelStageEvent event, Collection<Scene> scenes, long tick) {
        var camera = event.getCamera();
        var eye = camera.getPosition();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var view = RenderSystem.getModelViewStack();
        view.pushMatrix().mul(event.getModelViewMatrix());
        RenderSystem.applyModelViewMatrix();
        try {
            for (var scene : scenes) {
                var origin = scene.position(partial).subtract(eye);
                if (origin.lengthSqr() > 64 * 64) continue;
                double age = Math.max(0, tick - scene.started + partial);
                switch (scene.cue.phase()) {
                    case CHARGE -> {
                        if (scene.target() != null) vein(camera, origin, scene, age, scene.chargeStrength(tick + partial));
                    }
                    case ABORT -> vein(camera, origin, scene, age, scene.abortStrength * (1 - smooth(age / scene.cue.duration())));
                    case IGNITE -> flames(camera, origin, scene, age);
                }
            }
        } finally {
            try { BUFFERS.endBatch(); }
            finally {
                view.popMatrix();
                RenderSystem.applyModelViewMatrix();
            }
        }
    }

    private static void vein(Camera camera, Vec3 feet, Scene scene, double age, float strength) {
        var center = feet.add(0, scene.height * .60, 0);
        var nearSide = center.multiply(-1, 0, -1).normalize().scale(scene.width * .63);
        double size = (scene.width + .24) * (1.18 - strength * .30);
        card(BUFFERS.getBuffer(VEIN), camera, center.add(nearSide), size, size, age * .15, SINGLE, strength * .88f);
    }

    private static void flames(Camera camera, Vec3 feet, Scene scene, double age) {
        double end = scene.cue.duration();
        float fade = 1 - smooth((age - 3) / (end - 3));
        if (fade <= 0) return;
        float climb = smooth((age + .55) / 3);
        double tighten = 1 - .15 * Math.sin(Math.PI * Mth.clamp(age / 4, 0, 1));
        double radius = (scene.width * .71 + .08) * tighten;
        double retreat = smooth((age - end * .58) / Math.max(1, end * .42));
        radius *= 1 - .27 * retreat;
        double bottom = scene.height * Mth.lerp(climb, .52, .07);
        double top = scene.height * Mth.lerp(climb, .85, 1.65) * (1 - .48 * retreat);
        wrap(BUFFERS.getBuffer(WRAP), feet, radius, bottom, top, age, fade * climb * .80f * (1 - .35f * (float) retreat));
        tongues(BUFFERS.getBuffer(CORE), feet, radius, bottom, top, age, .97f * fade * (1 - .22f * (float) retreat), false);
        tongues(BUFFERS.getBuffer(RIM), feet, radius + .01, bottom, top, age, .82f * fade * (1 - .22f * (float) retreat), true);

        // The ignition reads first as a compact violet seed at the actual impact point.
        if (age < 5) {
            double seed = .22 + scene.width * (.20 + .16 * smooth(age / 2));
            var surface = feet.multiply(-1, 0, -1).normalize().scale(scene.width * .78);
            card(BUFFERS.getBuffer(VEIN), camera, feet.add(surface).add(0, scene.height * .79, 0), seed, seed,
                    age * .11, SINGLE, .98f * (1 - smooth((age - 1.75) / 3.25)));
        }

        if (age < 4.5) {
            double size = (scene.width + scene.height * .38) * (1.10 + .9 * smooth(age / 4));
            card(BUFFERS.getBuffer(COLLAPSE), camera, feet.add(0, scene.height * .58, 0),
                    size, size, 0, SINGLE, .85f * (1 - smooth(age / 4.5)));
        }
        int emberCount = Math.max(0, (int) Math.round(3 * Mth.clamp(VisualConfig.PARTICLE_BUDGET.get() / 192.0, 0, 1)));
        if (age > 1.5 && emberCount > 0) {
            var vertices = BUFFERS.getBuffer(EMBER);
            for (int index = 0; index < emberCount; index++) {
                double angle = age * .08 + index * CIRCLE / emberCount;
                double distance = radius * (1.2 + age * .045) * (1 - .25 * retreat);
                var center = feet.add(Math.cos(angle) * distance, scene.height * (.72 + .18 * index) + age * .053,
                        Math.sin(angle) * distance);
                double size = .20 + scene.width * .28;
                int frame = ((int) (age * .6) + index) & 3;
                card(vertices, camera, center, size, size * 1.5, angle, cell(frame, 4, 1, 512, 128), .60f * fade);
            }
        }
    }

    private static void wrap(VertexConsumer out, Vec3 feet, double radius, double bottom, double top, double age, float alpha) {
        float scroll = (float) (age * .055);
        for (int side = 0; side < WRAP_SIDES; side++) {
            var left = radial(side * CIRCLE / WRAP_SIDES).scale(radius);
            var right = radial((side + 1) * CIRCLE / WRAP_SIDES).scale(radius);
            var uv = new UV(scroll + (float) side / WRAP_SIDES, 0, scroll + (float) (side + 1) / WRAP_SIDES, 1);
            quad(out, feet.add(left).add(0, bottom, 0), feet.add(right).add(0, bottom, 0),
                    feet.add(right).add(0, top, 0), feet.add(left).add(0, top, 0), uv, alpha);
        }
    }

    private static void tongues(VertexConsumer out, Vec3 feet, double radius, double bottom,
                                double top, double age, float alpha, boolean rim) {
        for (int side = 0; side < TONGUES; side++) {
            double irregular = .14 * Math.sin(age * .48 + side * 1.73) + .055 * Math.sin(side * 4.91);
            double angle = side * CIRCLE / TONGUES + irregular;
            var direction = radial(angle);
            var start = direction.scale(radius * .73);
            double major = .5 + .5 * Math.sin(side * 2.37 + .8);
            double heightBias = .28 + .72 * major * major;
            var tangent = UP.cross(direction).scale(radius * (.37 + .16 * (1 - major)));
            var root = feet.add(start);
            var tip = root.add(direction.scale(radius * (.34 + .38 * heightBias)));
            double height = bottom + (top - bottom) * (.24 + .76 * heightBias);
            int frame = ((int) (age * 1.2) + 3 * side) & 15;
            quad(out, root.subtract(tangent).add(0, bottom, 0), root.add(tangent).add(0, bottom, 0),
                    tip.add(tangent).add(0, height, 0), tip.subtract(tangent).add(0, height, 0),
                    cell(frame, 4, 4, 1024, 1024), rim ? alpha * .90f : alpha);
        }
    }

    private static Vec3 radial(double angle) { return new Vec3(Math.cos(angle), 0, Math.sin(angle)); }

    private static UV cell(int frame, int cols, int rows, int width, int height) {
        float padU = .5f / width, padV = .5f / height;
        float col = frame % cols, row = frame / cols;
        return new UV(col / cols + padU, row / rows + padV, (col + 1) / cols - padU, (row + 1) / rows - padV);
    }

    private static void card(VertexConsumer out, Camera camera, Vec3 center, double width,
                             double height, double roll, UV uv, float alpha) {
        float sin = (float) Math.sin(roll), cos = (float) Math.cos(roll);
        var right = new Vector3f(cos, sin, 0).rotate(camera.rotation());
        var up = new Vector3f(-sin, cos, 0).rotate(camera.rotation());
        var x = new Vec3(right.x, right.y, right.z).scale(width * .5);
        var y = new Vec3(up.x, up.y, up.z).scale(height * .5);
        quad(out, center.subtract(x).subtract(y), center.add(x).subtract(y),
                center.add(x).add(y), center.subtract(x).add(y), uv, alpha);
    }

    private static void quad(VertexConsumer out, Vec3 a, Vec3 b, Vec3 c, Vec3 d, UV uv, float opacity) {
        int alpha = Mth.clamp(Math.round(opacity * 255), 0, 255);
        vertex(out, a, uv.u0, uv.v1, alpha);
        vertex(out, b, uv.u1, uv.v1, alpha);
        vertex(out, c, uv.u1, uv.v0, alpha);
        vertex(out, d, uv.u0, uv.v0, alpha);
    }

    private static void vertex(VertexConsumer out, Vec3 point, float u, float v, int alpha) {
        out.addVertex((float) point.x, (float) point.y, (float) point.z)
                .setColor(255, 255, 255, alpha).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(0, 1, 0);
    }

    static float smooth(double value) {
        float clamped = (float) Mth.clamp(value, 0, 1);
        return clamped * clamped * (3 - 2 * clamped);
    }
}
