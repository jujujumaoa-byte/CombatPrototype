package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.*;
import dev.combatprototype.visuals.VisualsMod;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.LargeFireball;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
public final class SusanooFireMesh {
    private static final RenderType HEAT=RenderType.entityTranslucentEmissive(
            ResourceLocation.fromNamespaceAndPath("combatprototype","susanoo/susanoo_white.png"),false);
    private record Impact(Vec3 point,long tick){}
    private static final List<Impact> impacts=new ArrayList<>();
    private static ClientLevel level;
    private static MultiBufferSource.BufferSource impulseBuffer;
    public static boolean owns(Entity e){
        if(!(e instanceof LargeFireball b))return false;
        var data=b.getItem().get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        return data!=null && data.contains("combatprototype:susanoo_fireball");
    }
    static void impact(Vec3 p){
        var world=Minecraft.getInstance().level;
        if(level!=world){impacts.clear();level=world;}
        if(world!=null)impacts.add(new Impact(p,world.getGameTime()));
    }
    private static void vertex(VertexConsumer out,PoseStack.Pose m,Vec3 p,int rgb,int alpha){
        out.addVertex(m,(float)p.x,(float)p.y,(float)p.z).setColor(rgb>>16&255,rgb>>8&255,rgb&255,alpha)
                .setUv(.5f,.5f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(m,0,1,0);
    }
    private static void quad(VertexConsumer out,PoseStack.Pose m,Vec3 a,Vec3 b,Vec3 c,Vec3 d,int rgb,int alpha){
        vertex(out,m,a,rgb,alpha);vertex(out,m,b,rgb,alpha);vertex(out,m,c,rgb,alpha);vertex(out,m,d,rgb,alpha);
    }
    private static Vec3 sphere(double lat,double angle,double radius){
        double r=radius*Math.cos(lat);return new Vec3(r*Math.cos(angle),radius*Math.sin(lat),r*Math.sin(angle));
    }
    private static void core(VertexConsumer out,PoseStack.Pose m,double radius,int light,int amber){
        for(int row=0;row<12;row++)for(int side=0;side<20;side++){
            double lat=Math.PI*(row/12.0-.5),to=lat+Math.PI/12,a=side*Math.PI/10,b=a+Math.PI/10;
            coreVertex(out,m,lat,a,radius,light,amber);coreVertex(out,m,to,a,radius,light,amber);
            coreVertex(out,m,to,b,radius,light,amber);coreVertex(out,m,lat,b,radius,light,amber);
        }
    }
    private static void coreVertex(VertexConsumer out,PoseStack.Pose m,double lat,double a,double r,int warm,int edge){
        Vec3 n=sphere(lat,a,1);
        double amount=Math.clamp(.43+.53*n.y+.21*n.z-.31*n.x,0,1);
        int rgb=net.minecraft.util.FastColor.ARGB32.lerp((float)amount,0xff000000|edge,0xff000000|warm);
        vertex(out,m,n.scale(r),rgb,255);
    }
    private static Vec3 tube(Vec3 right,Vec3 up,Vec3 axis,double length,double r,double a){
        return axis.scale(-length).add(right.scale(r*Math.cos(a))).add(up.scale(r*Math.sin(a)));
    }
    public static void draw(LargeFireball ball,float partial,PoseStack stack,MultiBufferSource buffers){
        var out=buffers.getBuffer(HEAT);var m=stack.last();double age=ball.tickCount+partial;
        var axis=ball.getDeltaMovement().normalize();if(axis.lengthSqr()<.01)axis=ball.getLookAngle();
        Vec3 right=axis.cross(Math.abs(axis.y)>.95?new Vec3(1,0,0):new Vec3(0,1,0)).normalize(),up=axis.cross(right);
        core(out,m,.395,0xFFF3BF,0xD9570F);
        int[] tones={0xFF6B1A,0xEA4B10,0xB2360C,0x8A2309,0x6E1608};
        for(int i=0;i<12;i++)for(int band=0;band<5;band++){
            double u=band/5.0,v=(band+1)/5.0;
            double root=i*Math.PI/6+age*.085, span=.40+(i%3)*.024, tail=1.12+.45*(.5+.5*Math.sin(i*2.54+age*.22));
            double a=root+u*.92,b=root+v*.92;
            double r=(.38+.08*Math.sin(u*Math.PI))*Math.pow(1-u,.72),s=(.38+.08*Math.sin(v*Math.PI))*Math.pow(1-v,.72);
            quad(out,m,tube(right,up,axis,tail*u,r,a),tube(right,up,axis,tail*v,s,b),
                    tube(right,up,axis,tail*v,s,b+span*(1-v*.62)),tube(right,up,axis,tail*u,r,a+span*(1-u*.62)),tones[band],248-12*band);
        }
    }
    @SubscribeEvent public static void world(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL || impacts.isEmpty())return;
        if(level!=Minecraft.getInstance().level){impacts.clear();return;}
        if(impulseBuffer==null)impulseBuffer=MultiBufferSource.immediate(new ByteBufferBuilder(16384));
        var stack=event.getPoseStack();var eye=event.getCamera().getPosition();float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var it=impacts.iterator();
        while(it.hasNext()){
            var hit=it.next();double age=level.getGameTime()-hit.tick+partial;if(age>=9){it.remove();continue;}
            var p=hit.point.subtract(eye);stack.pushPose();
            try{
                stack.mulPose(event.getModelViewMatrix());stack.translate(p.x,p.y,p.z);
                var out=impulseBuffer.getBuffer(HEAT);var m=stack.last();
                if(age<2.8)core(out,m,age<1.4?.42-.22*age:.12+.25*(age-1.4),0xFFF3BF,0xFF6B1A);
                double t=Math.clamp((age-1.4)/7.6,0,1);
                double r=age<1.4?.78-.44*age:.16+2.35*(1-Math.pow(1-t,2));
                for(int j=0;j<2;j++)for(int i=0;i<40;i++){
                    double a=i*Math.PI/20,b=a+Math.PI/20,rr=r*(j==0?1:.68),w=.052+.075*(1-t);
                    Vec3 x=new Vec3(Math.cos(a),.09*Math.sin(3*a+j),Math.sin(a)),y=new Vec3(Math.cos(b),.09*Math.sin(3*b+j),Math.sin(b));
                    double h=j*.23;
                    quad(out,m,x.scale(rr-w).add(0,h,0),y.scale(rr-w).add(0,h,0),y.scale(rr+w).add(0,h+.09,0),x.scale(rr+w).add(0,h+.09,0),j==0?0xFF6B1A:0xFFF3BF,(int)(236*(1-t)));
                }
            }finally{stack.popPose();}
        }
        impulseBuffer.endBatch();
    }
    private SusanooFireMesh(){}
}
