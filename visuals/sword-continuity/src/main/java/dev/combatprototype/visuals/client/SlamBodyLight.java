package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.combatprototype.client.ClientBodyslamState;
import dev.combatprototype.client.bodyslam.BodyslamElbows;
import dev.combatprototype.client.bodyslam.BodyslamRig;
import dev.combatprototype.ultimate.BodyslamTimeline;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

final class SlamBodyLight {
    private static final RenderType RIM=effect("fx_slam_skin_rim"), PRESSURE=effect("fx_chest_pressure");
    private static final RenderType LIGHT=RenderType.entityTranslucentEmissive(ResourceLocation.fromNamespaceAndPath("combatprototype","susanoo/susanoo_white.png"),false);
    private static final Map<AbstractClientPlayer,Basis> roots=new WeakHashMap<>();
    private static final Map<AbstractClientPlayer,Trail> trails=new WeakHashMap<>();
    private static final Map<AbstractClientPlayer,dev.combatprototype.client.ClientBodyslamFocus.FaceSocket> faces=new WeakHashMap<>();
    static dev.combatprototype.client.ClientBodyslamFocus.FaceSocket face(AbstractClientPlayer actor){return faces.get(actor);}
    private record Basis(Matrix4f inverse,Vec3 origin){}
    private record Trail(UUID cast,int tick,Vec3[] recent,Vec3[] previous){}
    private static RenderType effect(String id){return RenderType.entityTranslucentEmissive(VisualAssets.id("textures/effect/"+id+".png"),false);}
    static void before(RenderPlayerEvent.Pre e){
        if(!(e.getEntity() instanceof AbstractClientPlayer p))return;
        var state=ClientBodyslamState.caster(p);
        if(state==null || state.timing()!=BodyslamTimeline.B){roots.remove(p);trails.remove(p);faces.remove(p);return;}
        float partial=e.getPartialTick();
        roots.put(p,new Basis(new Matrix4f(e.getPoseStack().last().pose()).invert(),p.getPosition(partial).add(e.getRenderer().getRenderOffset(p,partial))));
    }
    static void clear(){roots.clear();trails.clear();faces.clear();}
    static void draw(AbstractClientPlayer actor,PlayerModel<?> model,PoseStack stack,MultiBufferSource out,float partial){
        if(actor.isInvisible() || !VisualConfig.TRIAL_EFFECTS.get())return;
        var state=ClientBodyslamState.caster(actor);
        var base=roots.get(actor);
        double edge=0;
        for(var entry:FinisherDance.scenes.entrySet()){
            var f=entry.getKey();var s=entry.getValue();
            if(s.level!=actor.level() || !(f.begin.actorUuid().equals(actor.getUUID())||f.begin.targetUuid().equals(actor.getUUID())))continue;
            double age=ClientEffects.tick+partial-s.origin;
            int settle=s.stop?53:28;
            if(age>=settle && age<settle+2)edge=1;
        }
        if(state==null || base==null){if(edge>0)rim(model,null,stack,out,0xFADAF5FF);return;}
        double t=ClientBodyslamState.motionTime(partial)-state.started();
        boolean extra=state.branch()==BodyslamTimeline.Branch.SUPER;
        double warm=t>=0&&t<17?Math.min(1,(t+1)/4)*Math.min(1,(17-t)/4):0;
        if(extra && t>=87 && t<115)warm=Math.max(warm,Math.min(1,(t-87)/3)*Math.min(1,(115-t)/4));
        if(extra && t>=115 && t<117)edge=1;
        if(warm>0 || edge>0)rim(model,BodyslamRig.sample(state,partial),stack,out,edge>0?0xFEFFF6E1:((int)(244*warm)<<24)|0xFFBD79);
        if(!extra)return;
        if(t>=33 && t<42){
            stack.pushPose();
            try{
                model.body.translateAndRotate(stack);
                var rel=new Matrix4f(base.inverse).mul(stack.last().pose());
                Vec3 center=new Vec3(0,.28,-.10);
                var camera=Minecraft.getInstance().gameRenderer.getMainCamera();
                Matrix4f back=rel.invert();
                double age=t-33,r=.24+.29*age;
                Vec3 side=vec(back.transformDirection(new Vector3f(camera.getLeftVector()))).scale(r);
                Vec3 up=vec(back.transformDirection(new Vector3f(camera.getUpVector()))).scale(r*.85);
                var v=out.getBuffer(PRESSURE);int tint=((int)(225*(1-age/9))<<24)|0xFFE9CF;
                tex(v,stack,center.add(side).add(up),0,0,tint);tex(v,stack,center.subtract(side).add(up),1,0,tint);
                tex(v,stack,center.subtract(side).subtract(up),1,1,tint);tex(v,stack,center.add(side).subtract(up),0,1,tint);
            }finally{stack.popPose();}
        }
        if(t<85 || t>=111){trails.remove(actor);faces.remove(actor);return;}
        stack.pushPose();
        try{
            model.head.translateAndRotate(stack);
            Matrix4f rel=new Matrix4f(base.inverse).mul(stack.last().pose());
            Matrix4f inv=new Matrix4f(rel).invert();
            Vec3[] eyes=new Vec3[2];
            Vec3[] local={new Vec3(-1.95/16,-3.46/16,-4.65/16),new Vec3(1.95/16,-3.46/16,-4.65/16)};
            for(int i=0;i<2;i++)eyes[i]=base.origin.add(vec(rel.transformPosition(local[i].toVector3f())));
            Vec3 center=eyes[0].lerp(eyes[1],.5);
            faces.put(actor,new dev.combatprototype.client.ClientBodyslamFocus.FaceSocket(state.cast(),center,
                    vec(rel.transformDirection(0,0,-1,new Vector3f())).normalize(),
                    vec(rel.transformDirection(1,0,0,new Vector3f())).normalize(),
                    ClientBodyslamState.renderedPosition(state,false,partial),ClientBodyslamState.motionTime(partial)));
            if(t<92)return;
            Trail old=trails.get(actor);
            boolean valid=old!=null&&old.cast.equals(state.cast())&&actor.tickCount-old.tick<=2;
            Vec3[] previous=valid?(old.tick==actor.tickCount?old.previous:old.recent):eyes;
            trails.put(actor,new Trail(state.cast(),actor.tickCount,eyes,previous));
            var v=out.getBuffer(LIGHT);
            double opacity=Math.min(1,(t-92+.3)/1.3)*Math.min(1,(111-t)/3);
            for(int i=0;i<2;i++){
                Vec3 c=local[i];double sign=i*2-1;
                Vec3 oldLocal=vec(inv.transformPosition(previous[i].subtract(base.origin).toVector3f()));
                Vec3 motion=oldLocal.subtract(c);
                if(motion.length()>.55)motion=motion.normalize().scale(.55);
                // Keep the visible wake forward of the face even while the actor tumbles.
                Vec3 tail=c.add(sign*.14+motion.x*.8,motion.y*.8,Math.min(-.004,motion.z*.85));
                Vec3 h=new Vec3(0,.022,0);
                int red=((int)(236*opacity)<<24)|0xFF1530,white=((int)(255*opacity)<<24)|0xFFF2CF;
                tex(v,stack,c.add(h),0,0,red);tex(v,stack,tail,1,0,0x00FF1B29);
                tex(v,stack,tail.add(0,-.004,0),1,1,0x00FF1B29);tex(v,stack,c.subtract(h),0,1,red);
                diamond(v,stack,c,.131,.016,red);diamond(v,stack,c,.016,.086,red);
                diamond(v,stack,c.add(0,0,-.002),.037,.016,white);
            }
        }finally{stack.popPose();}
    }
    private static void rim(PlayerModel<?> m,BodyslamRig.Frame frame,PoseStack stack,MultiBufferSource b,int tint){
        var out=b.getBuffer(RIM);
        for(var part:java.util.List.of(m.head,m.body,m.leftArm,m.rightArm,m.leftLeg,m.rightLeg)){
            float x=part.xScale,y=part.yScale,z=part.zScale;
            try{
                part.xScale=x*1.035f;part.yScale=y*1.012f;part.zScale=z*1.035f;
                float bend=frame==null?0:part==m.rightArm?frame.angles()[18]*frame.weight():part==m.leftArm?frame.angles()[19]*frame.weight():0;
                if(!BodyslamElbows.draw(part,bend,stack,out,LightTexture.FULL_BRIGHT,OverlayTexture.NO_OVERLAY,tint))
                    part.render(stack,out,LightTexture.FULL_BRIGHT,OverlayTexture.NO_OVERLAY,tint);
            }finally{part.xScale=x;part.yScale=y;part.zScale=z;}
        }
    }
    private static Vec3 vec(Vector3f p){return new Vec3(p.x,p.y,p.z);}
    private static void diamond(VertexConsumer v,PoseStack s,Vec3 c,double w,double h,int color){
        tex(v,s,c.add(-w,0,0),0,.5f,color);tex(v,s,c.add(0,-h,0),.5f,0,color);
        tex(v,s,c.add(w,0,0),1,.5f,color);tex(v,s,c.add(0,h,0),.5f,1,color);
    }
    private static void tex(VertexConsumer v,PoseStack s,Vec3 p,float u,float w,int color){
        v.addVertex(s.last().pose(),(float)p.x,(float)p.y,(float)p.z).setColor(color).setUv(u,w)
                .setLight(LightTexture.FULL_BRIGHT).setOverlay(OverlayTexture.NO_OVERLAY).setNormal(0,0,-1);
    }
    private SlamBodyLight(){}
}
