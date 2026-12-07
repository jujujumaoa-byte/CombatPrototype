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
    private static final RenderType EMBER = layer("ember_wisp_sheet");
    private static final MultiBufferSource.BufferSource BUFFERS = MultiBufferSource.immediate(new ByteBufferBuilder(4096));
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final double CIRCLE = Math.PI * 2;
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
                    case CHARGE, ABORT -> { }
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

    private static void flames(Camera camera, Vec3 feet, Scene scene, double age) {
        double end = scene.cue.duration();
        float fade = 1 - smooth((age - 3) / (end - 3));
        if (fade <= 0) return;
        float climb = smooth((age + .55) / 3);
        double tighten = 1 - .15 * Math.sin(Math.PI * Mth.clamp(age / 4, 0, 1));
        double radius = (scene.width * .71 + .08) * tighten;
        double retreat = smooth((age - end * .58) / Math.max(1, end * .42));
        radius *= 1 - .27 * retreat;
        double bottom = scene.height * Mth.lerp(climb, .52, .22);
        double top = scene.height * Mth.lerp(climb, .82, 1.16) * (1 - .48 * retreat);
        crown(feet,radius,bottom,top,age,fade);
        // The ignition reads first as a compact violet seed at the actual impact point.
        if (age < 5) {
            double seed = .22 + scene.width * (.20 + .16 * smooth(age / 2));
            var surface = feet.multiply(-1, 0, -1).normalize().scale(scene.width * .78);
            card(BUFFERS.getBuffer(VEIN), camera, feet.add(surface).add(0, scene.height * .79, 0), seed, seed,
                    age * .11, SINGLE, .98f * (1 - smooth((age - 1.75) / 3.25)));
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

    private static final RenderType INK=RenderType.entityTranslucentEmissive(
            ResourceLocation.fromNamespaceAndPath("combatprototype","susanoo/susanoo_white.png"),false);
    private static void crown(Vec3 feet,double radius,double low,double high,double age,float fade){
        var out=BUFFERS.getBuffer(INK);
        for(int i=0;i<7;i++){
            double angle=i*CIRCLE/7+.055*Math.sin(.43*age+i);
            Vec3 normal=radial(angle),side=UP.cross(normal);
            double seed=.5+.5*Math.sin(i*2.31+.68);
            double h=(high-low)*(.54+.46*seed);
            Vec3 base=feet.add(normal.scale(radius*(.70+.07*seed))).add(0,low+(high-low)*.18*(1-seed),0);
            double breadth=radius*(.18+.12*seed);
            for(int band=0;band<7;band++){
                double u=band/7.0,v=(band+1)/7.0;
                Vec3 p=spine(base,normal,side,h,breadth,u,i,age);
                Vec3 q=spine(base,normal,side,h,breadth,v,i,age);
                double ru=width(u)*breadth,rv=width(v)*breadth;
                for(int k=0;k<10;k++){
                    double t=k*CIRCLE/10,b=t+CIRCLE/10,center=(t+b)/2;
                    Vec3 left=side.scale(Math.cos(t)).add(normal.scale(.65*Math.sin(t)));
                    Vec3 right=side.scale(Math.cos(b)).add(normal.scale(.65*Math.sin(b)));
                    double outward=Math.sin(center);
                    int color=outward>.88 && u<.70 ? 0xAE66E7 : outward>.62 && u<.83 ? 0x6A318F :
                            outward>.3 && u<.86 ? 0x361845 : (k%3==0?0x1F102B:0x0C0912);
                    for(var point:java.util.List.of(p.add(left.scale(ru)),p.add(right.scale(ru)),q.add(right.scale(rv)),q.add(left.scale(rv))))
                        out.addVertex((float)point.x,(float)point.y,(float)point.z).setColor(color>>16&255,color>>8&255,color&255,(int)(250*fade))
                            .setUv(.5f,.5f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0,1,0);
                }
            }
        }
    }
    private static Vec3 spine(Vec3 base,Vec3 outward,Vec3 side,double height,double breadth,double u,int index,double age){
        return base.add(0,height*u,0).add(outward.scale(breadth*(1.32*Math.sin(Math.PI*u)-1.48*u*u*u)))
                .add(side.scale(breadth*(.66*Math.sin(5.2*u+.29*age+index)*u+.84*u*u)));
    }
    private static double width(double u){return (.76+.60*Math.sin(Math.PI*u))*Math.pow(1-u,.78);}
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
