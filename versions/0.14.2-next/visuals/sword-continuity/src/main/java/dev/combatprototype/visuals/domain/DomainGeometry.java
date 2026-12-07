package dev.combatprototype.visuals.domain;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.combatprototype.network.DomainVisualPayload.Phase;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3f;

final class DomainGeometry {
    static void draw(Minecraft mc, RenderLevelStageEvent event, List<DomainPresentation.Scene> visible, float partial, double now) {
        if (visible.isEmpty() && !DomainPresentation.marks().iterator().hasNext()) return;
        var camera = event.getCamera();
        Vec3 eye = camera.getPosition();
        var matrices = RenderSystem.getModelViewStack();
        var previousShader = RenderSystem.getShader();
        float[] color = RenderSystem.getShaderColor().clone();
        matrices.pushMatrix().mul(event.getModelViewMatrix());
        RenderSystem.applyModelViewMatrix();
        try {
            RenderSystem.enableDepthTest();
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            RenderSystem.setShaderColor(1, 1, 1, 1);

            var solid = triangles();
            for (var scene : visible) {
                switch (scene.phase()) {
                    case GARDEN_BUILD, GARDEN_ACTIVE, GARDEN_ABORT, GARDEN_END -> shell(solid, scene, eye, now, false);
                    default -> { }
                }
                if (scene.phase() == Phase.GARDEN_ACTIVE && scene.actor(mc.level) instanceof Warden warden)
                    wheel(solid, scene, warden, eye, partial, now);
            }
            drawBuffer(solid);

            RenderSystem.depthMask(false);
            var lights = triangles();
            for (var scene : visible) {
                if (scene.phase() == Phase.GARDEN_ACTIVE && scene.age(now) >= DomainPresentation.RISE_START) {
                    Vec3 origin = scene.state().focus().subtract(eye).add(0, .045, 0);
                    for (int i = 0; i < 3; i++) {
                        double age = (scene.age(now) - DomainPresentation.RISE_START) % 24;
                        double ringAge = (age + i * 8) % 24 / 24;
                        ring(lights, origin, .25 + 3.1 * ringAge, .13 + .14 * ringAge, 0x76728D, (int) (86 * (1 - ringAge)));
                    }
                } else if (scene.phase() == Phase.VOID_EXPAND && !DomainCompositor.available(mc)) {
                    shell(lights, scene, eye, now, true);
                }
                if (scene.phase() == Phase.VOID_WINDUP || scene.phase() == Phase.GARDEN_BUILD) {
                    var actor = scene.actor(mc.level);
                    Vec3 at = scene.actorPosition(mc.level, partial).subtract(eye).add(0, 1.28, 0);
                    if (actor != null) at = at.add(actor.getViewVector(partial).scale(.38));
                    motes(lights, at, .8 + .3 * Math.sin(scene.age(now)), now, 0xB1BCF6, 108, camera.rotation(), 10);
                }
            }
            for (var mark : DomainPresentation.marks()) {
                if (!(mark.actor(mc.level) instanceof LivingEntity victim) || !victim.isAlive()
                        || victim == mc.player && !camera.isDetached() || victim.distanceToSqr(eye) > 64 * 64) continue;
                double weight = mark.phase() == Phase.VOID_TARGET_END
                        ? 1 - DomainPresentation.smooth(mark.fraction(now)) : DomainPresentation.smooth((mark.age(now) + 1) / 4);
                if (weight <= 0) continue;
                Vec3 point = victim.getPosition(partial).subtract(eye).add(0, victim.getEyeHeight() + .21, 0);
                double scale = Mth.clamp(victim.getBbWidth() * .77, .29, 1.3);
                motes(lights, point, scale, now + victim.getId() * 1.15, 0xA4C7FF, (int) (225 * weight), camera.rotation(), 13);
                ring(lights, point.add(0, .28, 0), scale, .045, 0x8C97F4, (int) (116 * weight));
            }
            drawBuffer(lights);
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.setShaderColor(color[0], color[1], color[2], color[3]);
            RenderSystem.setShader(() -> previousShader);
            matrices.popMatrix();
            RenderSystem.applyModelViewMatrix();
        }
    }

    private static void shell(BufferBuilder vertices, DomainPresentation.Scene scene, Vec3 eye, double now, boolean fallbackVoid) {
        var state = scene.state();
        double radius = fallbackVoid ? scene.voidReach(now) : state.radius();
        if (radius <= .05) return;
        Vec3 origin = state.center().subtract(eye);
        boolean inside = origin.lengthSqr() < radius * radius;
        double age = scene.age(now), end = scene.fraction(now);
        double build = switch (scene.phase()) {
            case GARDEN_BUILD -> scene.build(now);
            case GARDEN_ABORT -> state.progress() * (1 - DomainPresentation.smooth(end));
            default -> 1;
        };
        if (build <= .005) return;
        var light = new ShellLight(origin.normalize(), inside, DomainArt.meshes.ink(), age, build,
                scene.phase() == Phase.GARDEN_ACTIVE ? 14 * Math.exp(-age * .20) : 0);
        for (var face : DomainArt.meshes.shell()) {
            var normal = face.center();
            double longitude = Math.atan2(normal.z, normal.x);
            double frontier = build * 2 - 1;
            if (build < .999 && normal.y > frontier + crestWave(longitude, age)) continue;
            double opacity = 1, drift = 0;
            if (scene.phase() == Phase.GARDEN_END) {
                double patch = shellPatch(longitude, normal.y);
                double threshold = .15 + patch * .57 + (1 - normal.y) * .10;
                if (end > threshold + .20) continue;
                opacity = 1 - DomainPresentation.smooth((end - threshold) / .20);
                drift = Math.max(0, end - threshold) * (.45 + patch) * 2.7;
            }
            int alpha = (int) (255 * (fallbackVoid ? .38 * scene.voidStrength(now) : opacity));
            if (alpha < 2) continue;
            shellVertex(vertices, origin, face.first(), radius + drift, light, fallbackVoid, alpha);
            shellVertex(vertices, origin, face.second(), radius + drift, light, fallbackVoid, alpha);
            shellVertex(vertices, origin, face.third(), radius + drift, light, fallbackVoid, alpha);
        }
    }

    private record ShellLight(Vec3 view, boolean inside, DomainArt.Ink ink, double age, double build, double crest) {}

    private static double crestWave(double longitude, double age) {
        return Math.sin(longitude * 11 + age * .38) * .064 + Math.sin(longitude * 4 - age * .3) * .062;
    }

    private static double shellPatch(double longitude, double y) {
        int row = Math.min(7, (int) ((y + 1) * 4));
        int column = (int) ((longitude + Math.PI) / (Math.PI * 2) * 24 + row * .5);
        long seed = row * 21530173L ^ Math.floorMod(column, 24) * 73654969L;
        return (seed & 0xffff) / 65535.0;
    }

    private static void shellVertex(BufferBuilder vertices, Vec3 origin, Vec3 surface, double radius, ShellLight light,
                                    boolean fallbackVoid, int alpha) {
        int color = 0x36367C;
        if (!fallbackVoid) {
            double angle = Math.atan2(surface.z, surface.x);
            double ink = light.ink == null ? .42 : light.ink.sample(angle / (Math.PI * 2) * 3 + light.age * .002,
                    surface.y * 1.08 - light.age * .002);
            double rim = light.inside ? 0 : Math.pow(1 - Math.min(1, Math.abs(surface.dot(light.view))), 3) * 7;
            double altitude = light.build * 2 - 1 + crestWave(angle, light.age);
            double edge = light.build < .999 ? Math.max(0, 1 - Math.abs(surface.y - altitude) / .16) * 34 : 0;
            int shade = (int) ((light.inside ? 12 : 5) + (light.inside ? 15 : 7) * ink * ink + rim + edge + light.crest);
            color = shade << 16 | Math.max(0, shade - 1) << 8 | (shade + 12);
        }
        vertices.addVertex((float) (origin.x + surface.x * radius), (float) (origin.y + surface.y * radius),
                (float) (origin.z + surface.z * radius)).setColor(alpha << 24 | color);
    }

    private static void wheel(BufferBuilder vertices, DomainPresentation.Scene scene, Warden warden, Vec3 eye,
                              float partial, double now) {
        double age = scene.age(now) - DomainPresentation.WHEEL_MANIFEST;
        if (age < 0) return;
        double open = DomainPresentation.smooth((age + 1) / 10);
        var pose = DomainPresentation.wardenPose(warden, partial);
        Vec3 center = warden.getPosition(partial).subtract(eye).add(0,
                warden.getBbHeight() + .40 + (pose == null ? 0 : pose.offset()), 0);
        float spin = (float) (age * .017 + .36 * DomainPresentation.smooth((scene.age(now) - DomainPresentation.WHEEL_CLANK) / 11));
        float lean = -.24F;
        double scale = .78 + .22 * open;
        double glint = Math.exp(-Math.abs(scene.age(now) - DomainPresentation.WHEEL_CLANK) * .24) * 53;
        for (var face : DomainArt.meshes.wheel()) {
            double rotation = (Math.atan2(face.center().z, face.center().x) + Math.PI) / (Math.PI * 2);
            if (rotation > open + .03) continue;
            int warmth = (int) (face.hash() * 33 + glint);
            int gold = (155 + warmth) << 16 | (119 + warmth) << 8 | (62 + warmth);
            triangle(vertices, center.add(wheelPoint(face.first(), scale, spin, lean)),
                    center.add(wheelPoint(face.second(), scale, spin, lean)), center.add(wheelPoint(face.third(), scale, spin, lean)),
                    gold, 255);
        }
    }

    private static Vec3 wheelPoint(Vec3 vertex, double scale, float spin, float lean) {
        return vertex.scale(scale).yRot(spin).xRot(lean);
    }

    private static void ring(BufferBuilder vertices, Vec3 center, double radius, double width, int rgb, int alpha) {
        for (int i = 0; i < 36; i++) {
            double a = i * Math.PI / 18;
            double b = (i + 1) * Math.PI / 18;
            Vec3 outerA = center.add(Math.cos(a) * radius, 0, Math.sin(a) * radius);
            Vec3 outerB = center.add(Math.cos(b) * radius, 0, Math.sin(b) * radius);
            Vec3 innerA = center.add(Math.cos(a) * (radius - width), 0, Math.sin(a) * (radius - width));
            Vec3 innerB = center.add(Math.cos(b) * (radius - width), 0, Math.sin(b) * (radius - width));
            triangle(vertices, innerA, outerA, outerB, rgb, alpha);
            triangle(vertices, innerA, outerB, innerB, rgb, alpha);
        }
    }

    private static void motes(BufferBuilder vertices, Vec3 center, double radius, double now, int rgb, int alpha,
                              org.joml.Quaternionf camera, int count) {
        Vec3 up = vector(new Vector3f(0, .042F, 0).rotate(camera));
        Vec3 right = vector(new Vector3f(.031F, 0, 0).rotate(camera));
        for (int index = 0; index < count; index++) {
            double angle = index * 2.39996 + now * .114;
            double height = (now * .037 + index * .47) % 1;
            double wave = .72 + .3 * Math.sin(height * Math.PI);
            Vec3 mote = center.add(Math.cos(angle) * radius * wave, height * .65 - .25, Math.sin(angle) * radius * wave);
            int brightness = (int) (alpha * (.45 + .55 * Math.sin(height * Math.PI)));
            triangle(vertices, mote.add(up), mote.add(right), mote.subtract(up), rgb, brightness);
            triangle(vertices, mote.add(up), mote.subtract(up), mote.subtract(right), rgb, brightness);
        }
    }

    private static Vec3 vector(Vector3f v) { return new Vec3(v.x, v.y, v.z); }

    private static void triangle(BufferBuilder target, Vec3 a, Vec3 b, Vec3 c, int rgb, int alpha) {
        vertex(target, a, rgb, alpha);
        vertex(target, b, rgb, alpha);
        vertex(target, c, rgb, alpha);
    }

    private static void vertex(BufferBuilder target, Vec3 v, int rgb, int alpha) {
        target.addVertex((float) v.x, (float) v.y, (float) v.z).setColor(alpha << 24 | rgb);
    }

    private static BufferBuilder triangles() { return Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR); }

    private static void drawBuffer(BufferBuilder vertices) {
        var mesh = vertices.build();
        if (mesh != null) BufferUploader.drawWithShader(mesh);
    }

    private DomainGeometry() {}
}
