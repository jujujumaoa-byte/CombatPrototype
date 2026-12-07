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
        if(level==null || VisualConfig.PARTICLE_BUDGET.get()==0)return;
        if(marks.size()>=24)marks.removeFirst();
        marks.add(new Mark(at,Vec3.directionFromRotation(0,yaw),length,level.getGameTime(),pass));
    }
    static void clear(){marks.clear();world=null;}
    @SubscribeEvent public static void render(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES || marks.isEmpty())return;
        if(Minecraft.getInstance().level!=world){clear();return;}
        long now=world.getGameTime();
        marks.removeIf(mark->now-mark.tick()>=5 || now<mark.tick());
        if(marks.isEmpty() || VisualConfig.PARTICLE_BUDGET.get()==0)return;
        if(buffers==null)buffers=MultiBufferSource.immediate(new ByteBufferBuilder(16384));
        var out=buffers.getBuffer(LIGHT);var eye=event.getCamera().getPosition();var pose=event.getPoseStack();
        for(var mark:marks){
            if(mark.at.distanceToSqr(eye)>48*48)continue;
            float age=now-mark.tick()+event.getPartialTick().getGameTimeDeltaPartialTick(false);
            Vec3 side=new Vec3(-mark.axis.z,0,mark.axis.x);
            int alpha=(int)(220*Math.clamp(1-age/5,0,1));
            if(mark.pass){
                for(int i=0;i<2;i++){
                    if(i==1 && age<1)continue;
                    Vec3 a=mark.at.add(mark.axis.scale(mark.reach*(i==0?.14:.82))).add(0,.72,0).subtract(eye);
                    strip(out,pose,a.add(side.scale(-.24)),a.add(side.scale(.14)).add(0,.52,0),.028,0xa780d7,alpha);
                }
            } else {
                Vec3 center=mark.at.subtract(eye);
                for(int flank=-1;flank<=1;flank+=2){
                    Vec3 a=center;
                    for(int j=1;j<=4;j++){
                        Vec3 b=center.add(side.scale((.17*j+(j%2)*.08)*flank*mark.reach))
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
