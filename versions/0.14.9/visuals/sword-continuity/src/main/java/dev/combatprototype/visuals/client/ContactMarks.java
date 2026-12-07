package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.combatprototype.visuals.VisualsMod;
import java.util.ArrayDeque;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** A three-tick fracture on a confirmed Black Flash and two marks across a confirmed pass. */
@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
public final class ContactMarks {
    private record Mark(Vec3 at, Vec3 axis, double reach, long tick, boolean pass) {}
    private static final ArrayDeque<Mark> marks = new ArrayDeque<>();
    private static final RenderType LIGHT = RenderType.entityTranslucent(ResourceLocation.fromNamespaceAndPath("combatprototype","susanoo/susanoo_white.png"));
    private static MultiBufferSource.BufferSource buffers;
    private static ClientLevel world;
    static void add(Vec3 at, float yaw, double length, boolean pass) {
        var level=Minecraft.getInstance().level;
        if(level!=world){clear();world=level;}
        if(level==null || !VisualConfig.TRIAL_EFFECTS.get())return;
        if(marks.size()>=24)marks.removeFirst();
        marks.add(new Mark(at,Vec3.directionFromRotation(0,yaw),length,level.getGameTime(),pass));
    }
    private record Armed(net.minecraft.world.entity.Entity entity,long expires) {}
    private static final java.util.Map<java.util.UUID,Armed> armed=new java.util.HashMap<>();
    static void arm(java.util.UUID id,net.minecraft.world.entity.Entity entity,int ticks){
        if(entity==null)return;
        var level=Minecraft.getInstance().level;
        if(world!=level){clear();world=level;}
        if(level!=null)armed.put(id,new Armed(entity,level.getGameTime()+ticks));
    }
    static void unarm(java.util.UUID id){armed.remove(id);}
    static void clear(){marks.clear();armed.clear();world=null;}
    @SubscribeEvent public static void render(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES || marks.isEmpty() && armed.isEmpty())return;
        if(Minecraft.getInstance().level!=world){clear();return;}
        long now=world.getGameTime();
        marks.removeIf(mark->now-mark.tick()>=(mark.pass?5:11) || now<mark.tick());
        armed.values().removeIf(mark->mark.expires<=now || mark.entity.isRemoved() || !mark.entity.isAlive());
        if(!VisualConfig.TRIAL_EFFECTS.get() || marks.isEmpty() && armed.isEmpty())return;
        if(buffers==null)buffers=MultiBufferSource.immediate(new ByteBufferBuilder(16384));
        var out=buffers.getBuffer(LIGHT);var eye=event.getCamera().getPosition();var pose=event.getPoseStack();
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for(var active:armed.values()){
            if(!(active.entity instanceof net.minecraft.world.entity.player.Player actor))continue;
            boolean right=actor.getMainArm()==net.minecraft.world.entity.HumanoidArm.RIGHT;
            Vec3 forward=Vec3.directionFromRotation(0,actor.yBodyRot);
            Vec3 side=new Vec3(-forward.z,0,forward.x).scale(right?-1:1);
            boolean first=actor==Minecraft.getInstance().player && Minecraft.getInstance().options.getCameraType().isFirstPerson();
            Vec3 base=first ? actor.getEyePosition(partial).add(actor.getViewVector(partial).scale(.47)).add(side.scale(.22)).add(0,-.16,0)
                : actor.getPosition(partial).add(side.scale(.34)).add(forward.scale(.13)).add(0,1.02,0);
            Vec3 wrist=base.subtract(eye);
            strip(out,pose,wrist,wrist.add(forward.scale(.12)).add(0,.085,0),first?.007:.015,0xa52334,190);
        }
        for(var mark:marks){
            if(mark.at.distanceToSqr(eye)>48*48)continue;
            float age=now-mark.tick()+event.getPartialTick().getGameTimeDeltaPartialTick(false);
            Vec3 side=new Vec3(-mark.axis.z,0,mark.axis.x);
            int alpha=(int)(230*Math.clamp(1-age/(mark.pass?5:11),0,1));
            if(mark.pass){
                for(int i=0;i<2;i++){
                    if(i==1 && age<1)continue;
                    Vec3 a=mark.at.add(mark.axis.scale(mark.reach*(i==0?.14:.82))).add(0,.72,0).subtract(eye);
                    strip(out,pose,a.add(side.scale(-.24)),a.add(side.scale(.14)).add(0,.52,0),.028,0xa780d7,alpha);
                }
            } else {
                Vec3 center=mark.at.subtract(eye).add(mark.axis.scale(Math.max(0,age-3)*.035));
                double core=Math.max(.025,.105*(1-age/11));
                strip(out,pose,center.add(0,-core,0),center.add(0,core,0),core,0x160b18,alpha);
                if(age<1)continue;
                double growth=Math.min(1,(age-1)/2);
                if(age>=4 && mark.reach>=1 && !VisualConfig.REDUCED_FLASH.get()){
                    double radius=.10+(age-4)*.065;
                    for(int j=0;j<12;j++){
                        double a=j*Math.PI/6,b=(j+1)*Math.PI/6;
                        Vec3 start=center.add(side.scale(radius*Math.cos(a))).add(0,radius*.6*Math.sin(a),0);
                        Vec3 end=center.add(side.scale(radius*Math.cos(b))).add(0,radius*.6*Math.sin(b),0);
                        strip(out,pose,start,end,.009,0xbb6170,alpha/2);
                    }
                }
                for(int flank=-1;flank<=1;flank+=2){
                    Vec3 a=center;
                    for(int j=1;j<=4;j++){
                        Vec3 b=center.add(side.scale((.17*j+(j%2)*.08)*flank*mark.reach*growth))
                            .add(mark.axis.scale(.05*j)).add(0,(j%2==0?.025:.19)*flank+.045*j,0);
                        strip(out,pose,a,b,.045*(1-.12*j),0xb61939,alpha);
                        strip(out,pose,a,b,.022*(1-.12*j),0x140b1a,alpha);
                        a=b;
                    }
                }
            }
        }
        buffers.endBatch();
    }
    private static void strip(VertexConsumer out,PoseStack pose,Vec3 a,Vec3 b,double width,int color,int alpha){
        Vec3 normal=b.subtract(a).cross(a).normalize().scale(width);
        for(Vec3 v:new Vec3[]{a.subtract(normal),b.subtract(normal.scale(.55)),b.add(normal.scale(.55)),a.add(normal)}){
            out.addVertex(pose.last().pose(),(float)v.x,(float)v.y,(float)v.z).setColor(color>>16,(color>>8)&255,color&255,alpha)
               .setUv(.5f,.5f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0,1,0);
        }
    }
    private ContactMarks(){}
}
