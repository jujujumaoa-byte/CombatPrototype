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
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Quaternionf;

public final class FinisherDanceRenderer {
    private static RenderType texture(String name){
        return RenderType.entityTranslucentEmissive(ResourceLocation.fromNamespaceAndPath("combatprototype_visuals","textures/effect/"+name+".png"));
    }
    private static final RenderType BEAM=texture("fx_slash_crescent_beam");
    private static final RenderType STAR=texture("fx_hit_starburst_cross");
    private static final RenderType GLASS=texture("fx_glass_shatter_shards");
    private static MultiBufferSource.BufferSource buffers;
    private static final Vec3 UP=new Vec3(0,1,0);

    public static void draw(RenderLevelStageEvent event){
        var mc=Minecraft.getInstance();
        if(mc.level==null||ExpansionEffects.FINISHERS.isEmpty())return;
        if(buffers==null)buffers=MultiBufferSource.immediate(new ByteBufferBuilder(131072));
        Vec3 eye=event.getCamera().getPosition();
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        double now=ClientEffects.tick+partial;
        PoseStack pose=event.getPoseStack();
        for(var f:ExpansionEffects.FINISHERS.values()){
            var scene=FinisherDance.scenes.get(f);
            if(scene==null||scene.level!=mc.level||eye.distanceToSqr(f.last)>80*80)continue;
            double burst=scene.flashAt<0?-1:now-scene.flashAt;
            var target=mc.level.getEntity(f.begin.targetId());
            AABB skin=target!=null&&target.getUUID().equals(f.begin.targetUuid())?target.getBoundingBox().inflate(.025):null;
            for(var stroke:scene.strokes){
                if(stroke==null)continue;
                double age=now-stroke.born();
                if(age<0)continue;
                double swing=stroke.thrust()?2.10:3.30;
                double progress=Math.clamp(age/swing,0,1);
                double tip=progress*progress*(3-2*progress);
                double glow=scene.stop&&burst>=0?Math.sin(Math.PI*.5*Math.clamp(burst/1.6,0,1)):0;
                double opacity=scene.stop?(stroke.index()>=6?1:scene.strokes[6]!=null&&burst<0?.36:.80):Math.max(.14,1-Math.clamp((age-3)/2.8,0,1));
                if(burst>=0)opacity*=1-Math.clamp((burst-(scene.stop?1.90:0))/(scene.stop?1.05:2),0,1);
                if(tip>0&&opacity>.002)wave(pose,stroke,eye,tip,opacity,glow,scene.stop);
                if(scene.stop&&burst>=1.3&&burst<13.5)fracture(pose,stroke,eye,burst);
                if(burst<0 && progress<1)drawSword(mc,pose,f,stroke.point(tip),stroke.radial(tip).scale(.72).add(stroke.tangent(tip).scale(.69)).normalize(),
                        stroke.normal(),eye,1.15f);
                if(burst<0 && tip>.34 && age<swing+1.15){
                    Vec3 contact=stroke.middle();
                    if(skin!=null)contact=skin.clip(eye,contact).orElse(contact);
                    double flash=Math.max(0,age-swing*.43);
                    sprite(pose,STAR,eye,contact,.38+.19*Math.sin(Math.min(1,flash)*Math.PI),0,
                            Math.min(3,(int)(flash*1.8)),4,1,0xFFFAFF,(int)(236*Math.max(0,1-flash/2.9)));
                }
            }
        }
        buffers.endBatch();
    }
    private static Vec3 lip(FinisherDance.Stroke s,double u,double v,double swell){
        double w=s.thickness(u);
        return s.point(u).add(s.radial(u).scale(w*(.08*swell-v*(1+.52*swell))));
    }
    private static void wave(PoseStack pose,FinisherDance.Stroke s,Vec3 eye,double tip,double alpha,double swell,boolean stop){
        var out=buffers.getBuffer(BEAM);
        int inner=stop?(s.index()==7?0xA996FF:0x4CB9FD):0xAC63FA;
        for(int i=0;i<48;i++){
            double u=i/48.,v=Math.min((i+1)/48.,tip);
            if(v<=u)break;
            Vec3 a=lip(s,u,0,swell).subtract(eye),b=lip(s,v,0,swell).subtract(eye);
            Vec3 c=lip(s,v,1,swell).subtract(eye),d=lip(s,u,1,swell).subtract(eye);
            int fill=mix(inner,0xF7FDFF,swell*.82);
            // The convex lip is a crisp continuous cutting edge. The trailing half is a feathered painted wash.
            int strength=(int)(255*Math.min(1,alpha*(1+.45*swell)));
            vertex(out,pose,a,u,0,0xFFFFFF,strength);vertex(out,pose,b,v,0,0xFFFFFF,strength);
            vertex(out,pose,c,v,1,fill,strength);vertex(out,pose,d,u,1,fill,strength);
        }
    }
    private static int mix(int a,int b,double x){
        int rgb=0;
        for(int shift=0;shift<=16;shift+=8)rgb|=((int)Math.round(((a>>shift)&255)*(1-x)+((b>>shift)&255)*x))<<shift;
        return rgb;
    }
    private static void fracture(PoseStack pose,FinisherDance.Stroke s,Vec3 eye,double burst){
        var out=buffers.getBuffer(GLASS);
        for(int i=0;i<28;i++){
            int seed=s.index()*29+i;
            double u=(i+.5)/28.0,delay=1.3+.82*(.5+.5*Math.sin(seed*7.71));
            double flight=burst-delay;
            if(flight<0)continue;
            Vec3 outward=s.radial(u),blade=s.tangent(u),normal=s.normal();
            double side=Math.sin(seed*17.21),slip=Math.cos(seed*4.27);
            Vec3 origin=lip(s,u,.22+.29*(1+side),1);
            Vec3 direction=outward.scale(.22+.08*slip).add(blade.scale(.12*side)).add(normal.scale(.13*slip));
            Vec3 center=origin.add(direction.scale(flight)).add(0,-.009*flight*flight,0).subtract(eye);
            double turn=flight*(.12+.11*side);
            Vec3 spine=blade.scale(Math.cos(turn)).add(normal.scale(Math.sin(turn))).normalize();
            Vec3 width=outward.scale(.036+.055*(1+slip)*.5);
            double length=(.25+.14*(1+side))*(1+.25*Math.min(1,flight));
            int alpha=(int)(246*CombatScreenFxConfig.glass.get()*Math.clamp(flight/.7,0,1)*Math.clamp((12-flight)/4,0,1));
            Vec3 heel=center.subtract(spine.scale(length)),tip=center.add(spine.scale(length*.86));
            vertex(out,pose,heel,0,.52,0xB2EEFF,alpha);vertex(out,pose,center.add(width),.47,0,0xFFFFFF,alpha);
            vertex(out,pose,tip,1,.45,0xF9FEFF,alpha);vertex(out,pose,center.subtract(width.scale(.61)),.59,1,0x77BFEE,alpha);
        }
    }

    private static void sprite(PoseStack pose,RenderType material,Vec3 eye,Vec3 point,double size,double spin,int cell,int cols,int rows,int rgb,int alpha){
        Vec3 p=point.subtract(eye);
        Vec3 right=p.cross(UP).normalize();if(right.lengthSqr()<1e-7)right=new Vec3(1,0,0);
        Vec3 up=right.cross(p).normalize();
        Vec3 w=right.scale(Math.cos(spin)*size).add(up.scale(Math.sin(spin)*size));
        Vec3 h=up.scale(Math.cos(spin)*size).subtract(right.scale(Math.sin(spin)*size));
        double u=(cell%cols)/(double)cols,v=(cell/cols)/(double)rows,du=1.0/cols,dv=1.0/rows;
        var out=buffers.getBuffer(material);
        vertex(out,pose,p.subtract(w).subtract(h),u,v+dv,rgb,alpha);vertex(out,pose,p.add(w).subtract(h),u+du,v+dv,rgb,alpha);
        vertex(out,pose,p.add(w).add(h),u+du,v,rgb,alpha);vertex(out,pose,p.subtract(w).add(h),u,v,rgb,alpha);
    }
    private static void vertex(VertexConsumer out,PoseStack pose,Vec3 p,double u,double v,int rgb,int alpha){
        out.addVertex(pose.last().pose(),(float)p.x,(float)p.y,(float)p.z).setColor((rgb>>16)&255,(rgb>>8)&255,rgb&255,alpha)
           .setUv((float)u,(float)v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0,1,0);
    }
    private static void drawSword(Minecraft mc, PoseStack pose, ExpansionEffects.Finisher f, Vec3 tip,
                                  Vec3 aim, Vec3 travel, Vec3 eye, float scale) {
        Vec3 at = tip.subtract(aim.scale(.48*scale)).subtract(eye);
        pose.pushPose();
        try {
            pose.translate(at.x,at.y,at.z);
            Vec3 normal=aim.cross(travel);
            if(normal.lengthSqr()<1e-8)normal=aim.cross(Math.abs(aim.y)<.9?new Vec3(0,1,0):new Vec3(1,0,0));
            normal=normal.normalize();
            Vec3 edge=normal.cross(aim).normalize();
            var basis=new org.joml.Matrix3f().setColumn(0,aim.subtract(edge).scale(.7071067812).toVector3f())
                    .setColumn(1,aim.add(edge).scale(.7071067812).toVector3f()).setColumn(2,normal.toVector3f());
            pose.mulPose(new Quaternionf().setFromNormalized(basis));
            pose.scale(scale,scale,scale);
            mc.getItemRenderer().renderStatic(f.sword, ItemDisplayContext.NONE, LightTexture.FULL_BRIGHT,
                    OverlayTexture.NO_OVERLAY, pose, buffers, mc.level, f.begin.actorId());
            ExpansionRenderer.swordModels++;
        } finally { pose.popPose(); }
    }


    private FinisherDanceRenderer(){}
}
