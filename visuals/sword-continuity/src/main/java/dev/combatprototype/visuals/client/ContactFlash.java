package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.combatprototype.attack.ContactCue.Kind;
import dev.combatprototype.visuals.VisualsMod;
import java.util.ArrayDeque;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
public final class ContactFlash {
    private static final RenderType LIGHT=RenderType.entityTranslucentEmissive(ResourceLocation.fromNamespaceAndPath("combatprototype","susanoo/susanoo_white.png"),false);
    private static final ArrayDeque<Mark> marks=new ArrayDeque<>();
    private static MultiBufferSource.BufferSource buffers;
    private static ClientLevel level;
    private record Mark(Kind kind,Vec3 at,float yaw,long start,boolean black,net.minecraft.world.entity.Entity target){}
    static void add(Kind k,Vec3 at,float yaw,boolean black,net.minecraft.world.entity.Entity target){
        var world=Minecraft.getInstance().level;
        if(world!=level){marks.clear();level=world;}
        if(level==null||!VisualConfig.TRIAL_EFFECTS.get())return;
        if(marks.size()>=32)marks.removeFirst();
        marks.add(new Mark(k,at,yaw,level.getGameTime(),black,target));
    }
    public static void eye(PlayerModel<?> m,PoseStack pose,MultiBufferSource buffers,float weight){
        if(weight<.12f)return;
        pose.pushPose();
        try{
            m.head.translateAndRotate(pose);
            var v=buffers.getBuffer(LIGHT);var p=new Vec3(-.119,-.218,-.315);
            diamond(v,pose,p,new Vec3(.068,0,0),new Vec3(0,.018,0),0x7AE7FF,(int)(210*weight));
            diamond(v,pose,p.add(0,0,-.001),new Vec3(.030,0,0),new Vec3(0,.011,0),0xF4F7FF,(int)(252*weight));
        }finally{pose.popPose();}
    }
    @SubscribeEvent public static void draw(RenderLevelStageEvent e){
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL || marks.isEmpty())return;
        if(Minecraft.getInstance().level!=level){marks.clear();return;}
        double now=level.getGameTime()+e.getPartialTick().getGameTimeDeltaPartialTick(false);
        marks.removeIf(m->now-m.start>=(m.kind==Kind.JAB?2:3) || now<m.start);
        if(marks.isEmpty())return;
        if(buffers==null)buffers=MultiBufferSource.immediate(new ByteBufferBuilder(16384));
        var view=RenderSystem.getModelViewStack();view.pushMatrix().mul(e.getModelViewMatrix());RenderSystem.applyModelViewMatrix();
        try{
            Vec3 eye=e.getCamera().getPosition();
            var v=buffers.getBuffer(LIGHT);PoseStack pose=new PoseStack();
            for(var m:marks){
                Vec3 point=m.at;
                // Keep the flash on the visible skin of the contact without pulling it through intervening scenery.
                if(m.target!=null && m.target.isAlive() && m.target.level()==level){
                    var surface=m.target.getBoundingBox().inflate(.035).clip(eye,point);
                    if(surface.isPresent()){
                        Vec3 shift=surface.get().subtract(point);double len=shift.length();
                        if(len>.001)point=point.add(shift.scale(Math.min(.48,len)/len));
                    }
                }
                Vec3 at=point.subtract(eye);Vec3 toward=at.normalize();at=at.subtract(toward.scale(.045));
                Vec3 side=toward.cross(new Vec3(0,1,0)).normalize(),up=side.cross(toward);
                double age=now-m.start;
                double life=1-age/(m.kind==Kind.JAB?2:3);int alpha=(int)(224*life+28);
                double weight=(VisualConfig.REDUCED_FLASH.get()?.7:1)*(.83+.24*Math.sin(Math.min(1,age)*Math.PI/2));
                if(m.kind==Kind.JAB){
                    diamond(v,pose,at,side.scale(.44*weight),up.scale(.063*weight),0xAD6CDE,alpha);
                    diamond(v,pose,at,up.scale(.36*weight),side.scale(.052*weight),0xD7AEF6,alpha);
                    diamond(v,pose,at,side.scale(.24),up.scale(.047),0xFFFAFF,alpha);
                    if(m.black)for(int k:new int[]{-1,1}){
                        Vec3 a=at;for(int i=1;i<=4;i++){
                            Vec3 b=at.add(side.scale(k*.115*i)).add(up.scale(k*(i%2==1?.12:.035)));
                            Vec3 n=b.subtract(a).cross(toward).normalize();
                            band(v,pose,a,b,n.scale(.033),0x180B17,alpha);
                            band(v,pose,a,b,n.scale(.013),0xCD163B,alpha);a=b;
                        }
                    }
                }else if(m.kind==Kind.BLOCK){
                    for(int i=-1;i<=1;i++)diamond(v,pose,at.add(up.scale(.067*i)),side.scale(i==0?.29:.20),up.scale(.016),i==0?0xA57D43:0x695033,alpha);
                }else{
                    for(int i=0;i<7;i++){
                        double a=.40+i*.87, r=(.27+.15*(i%3))*weight;
                        Vec3 dir=side.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
                        Vec3 n=dir.cross(toward).normalize(),origin=at.add(dir.scale(.03+age*.035));
                        diamond(v,pose,origin.add(dir.scale(r*.5)),dir.scale(r*.5),n.scale(.023),0xFFCF68,alpha);
                    }
                    diamond(v,pose,at,side.scale(.145),up.scale(.095),0xFFFCDA,alpha);
                }
            }
        }finally{try{buffers.endBatch();}finally{view.popMatrix();RenderSystem.applyModelViewMatrix();}}
    }
    private static void diamond(VertexConsumer v,PoseStack p,Vec3 at,Vec3 a,Vec3 b,int col,int alpha){
        vertex(v,p,at.subtract(a),col,alpha);vertex(v,p,at.add(b),col,alpha);vertex(v,p,at.add(a),col,alpha);vertex(v,p,at.subtract(b),col,alpha);
    }
    private static void band(VertexConsumer v,PoseStack p,Vec3 a,Vec3 b,Vec3 n,int col,int alpha){
        vertex(v,p,a.subtract(n),col,alpha);vertex(v,p,b.subtract(n),col,alpha);vertex(v,p,b.add(n),col,alpha);vertex(v,p,a.add(n),col,alpha);
    }
    private static void vertex(VertexConsumer v,PoseStack p,Vec3 at,int c,int a){
        v.addVertex(p.last().pose(),(float)at.x,(float)at.y,(float)at.z).setColor(c>>16,(c>>8)&255,c&255,a).setUv(.5f,.5f)
         .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0,1,0);
    }
    private ContactFlash(){}
}
