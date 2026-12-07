package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import static dev.combatprototype.network.FinisherStatePayload.*;

/** Weapon, sound emitter and ribbon all follow the same target-local sword path. */
public final class FinisherDanceRenderer {
    private static final RenderType LIGHT = RenderType.entityTranslucent(
            ResourceLocation.fromNamespaceAndPath("combatprototype", "susanoo/susanoo_white.png"));
    private static MultiBufferSource.BufferSource buffers;

    public static void draw(RenderLevelStageEvent event) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || ExpansionEffects.FINISHERS.isEmpty()) return;
        if (buffers == null) buffers = MultiBufferSource.immediate(new ByteBufferBuilder(65536));
        Vec3 eye = event.getCamera().getPosition();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        double now = ClientEffects.tick + partial;
        // The caller's stack already contains this stage's model-view transform.
        PoseStack pose = event.getPoseStack();
        for (var f : ExpansionEffects.FINISHERS.values()) {
            var scene = FinisherDance.scenes.get(f);
            if (scene == null || scene.level != mc.level || f.stage < SWORDS_APPEAR || eye.distanceToSqr(f.last) > 80*80) continue;
            var target = ExpansionEffects.entity(f.begin.targetId(), f.begin.targetUuid());
            if (target == null && scene.flashAt < 0) continue;
            double height = target == null ? 1.8 : target.getBbHeight();
            double width = target == null ? .6 : target.getBbWidth();
            Vec3 position = target == null ? f.last : target.getPosition(partial);
            Vec3 chest = position.add(0, height * .56, 0);
            boolean strike = f.stage == THRUST || f.stage == SLASH;
            double stroke = strike ? FinisherSwordPath.progress(f.stage, f.index, f.begin.duration(), now - f.milestoneAt) : 0;
            for (int i = 0; i < 4; i++) {
                var path = new FinisherSwordPath(i, scene.yaw, chest, width, height);
                boolean current = strike && i == f.index;
                boolean spent = (scene.cuts & (1 << i)) != 0;
                if (f.stage <= SLASH && (!spent || current)) {
                    Vec3 tip = f.begin.timeStop() ? path.guard() : path.slice(0);
                    Vec3 aim = f.begin.timeStop() ? path.aim() : path.sliceDirection(0);
                    float scale = f.stage == SWORDS_APPEAR ? (float) Math.clamp((now-f.milestoneAt+.15)/2,0,1) : 1;
                    if (current && f.stage == THRUST) {
                        double drive = ease(Math.min(1, stroke/.62));
                        tip = stroke < .62 ? path.thrust(drive) : path.contact().lerp(path.slice(0), ease((stroke-.62)/.38));
                        if (stroke >= .62) aim = aim.lerp(path.sliceDirection(0), ease((stroke-.62)/.38)).normalize();
                        if (stroke > .035 && stroke < .82) {
                            double tail = Math.max(0, drive - .69);
                            ribbon(pose, path, false, tail, drive, eye, .014, (int)(218*Math.min(1,(.82-stroke)*8)));
                        }
                    } else if (current) {
                        double drive = ease(Math.min(1, stroke/.77));
                        tip = path.slice(drive);
                        aim = path.sliceDirection(drive);
                        scale *= (float) Math.min(1,(1-stroke)/.21);
                        if (stroke > .03 && stroke < .86)
                            ribbon(pose,path,true,Math.max(0,drive-.47),drive,eye,.029,(int)(205*Math.min(1,(.86-stroke)*8)));
                    }
                    if (scale > .02) drawSword(mc, pose, f, tip, aim, eye, scale);
                }
                if (!spent) continue;
                double flash = scene.flashAt < 0 ? 0 : Math.clamp(1 - (now - scene.flashAt)/3,0,1);
                double fresh = Math.clamp(1 - (now - scene.slashAt[i])/4,0,1);
                if (f.stage >= DAMAGE && flash <= 0) continue;
                // A fresh slash leaves a short incision. The same four cuts brighten only on a confirmed hit.
                double strength = Math.max(flash, fresh * .36);
                if (strength > .005)
                    ribbon(pose,path,true,.32,.68,eye,.012+.017*flash,(int)(strength*245));
            }
        }
        buffers.endBatch();
    }

    private static double ease(double t) { return t*t*(3-2*t); }

    private static void drawSword(Minecraft mc, PoseStack pose, ExpansionEffects.Finisher f, Vec3 tip,
                                  Vec3 aim, Vec3 eye, float scale) {
        Vec3 at = tip.subtract(aim.scale(.48*scale)).subtract(eye);
        pose.pushPose();
        try {
            pose.translate(at.x,at.y,at.z);
            pose.mulPose(new Quaternionf().rotationTo(new Vector3f(.7071068f,.7071068f,0),aim.toVector3f()));
            pose.scale(scale,scale,scale);
            mc.getItemRenderer().renderStatic(f.sword, ItemDisplayContext.NONE, LightTexture.FULL_BRIGHT,
                    OverlayTexture.NO_OVERLAY, pose, buffers, mc.level, f.begin.actorId());
            ExpansionRenderer.swordModels++;
        } finally { pose.popPose(); }
    }

    private static void ribbon(PoseStack pose, FinisherSwordPath path, boolean arc, double start, double end,
                               Vec3 eye, double width, int alpha) {
        if (end <= start || alpha < 1 || VisualConfig.PARTICLE_BUDGET.get() <= 0) return;
        var out = buffers.getBuffer(LIGHT);
        int count = arc && VisualConfig.PARTICLE_BUDGET.get() >= 12 ? 12 : 3;
        for (int i=0;i<count;i++) {
            double u = i/(double)count, v = (i+1)/(double)count;
            double ta = Mth.lerp(u,start,end), tb = Mth.lerp(v,start,end);
            Vec3 a = (arc ? path.slice(ta) : path.thrust(ta)).subtract(eye);
            Vec3 b = (arc ? path.slice(tb) : path.thrust(tb)).subtract(eye);
            Vec3 normal = b.subtract(a).cross(a).normalize();
            Vec3 w0 = normal.scale(width*(.06+.94*Math.sin(u*Math.PI*.62))*Math.sqrt(u));
            Vec3 w1 = normal.scale(width*(.06+.94*Math.sin(v*Math.PI*.62))*Math.sqrt(v));
            int tailAlpha = (int) (alpha * (.12 + .88*u));
            int headAlpha = (int) (alpha * (.12 + .88*v));
            vertex(out,pose,a.subtract(w0),tailAlpha,arc); vertex(out,pose,b.subtract(w1),headAlpha,arc);
            vertex(out,pose,b.add(w1),headAlpha,false); vertex(out,pose,a.add(w0),tailAlpha,false);
        }
    }
    private static void vertex(VertexConsumer out, PoseStack pose, Vec3 p, int alpha, boolean violet) {
        out.addVertex(pose.last().pose(),(float)p.x,(float)p.y,(float)p.z)
                .setColor(violet?154:224,violet?107:241,255,alpha).setUv(.5f,.5f).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(0,1,0);
    }

    private FinisherDanceRenderer() {}
}