package dev.combatprototype.client.bodyslam;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.combatprototype.client.ClientBodyslamState;
import dev.combatprototype.network.BodyslamStatePayload;
import dev.combatprototype.ultimate.BodyslamTimeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Plant the lowest submitted skin vertex on the actual collision surface, after posing the limbs. */
public record BodyslamFloorContact(Matrix4f inverseRoot,double groundOffset,double weight) {
    public static BodyslamFloorContact sample(LivingEntity body,BodyslamStatePayload p,boolean victim,float partial,PoseStack stack,double offsetY){
        if(p==null || p.timing()!=BodyslamTimeline.B)return null;
        boolean extra=p.branch()==BodyslamTimeline.Branch.SUPER;
        double age=ClientBodyslamState.motionTime(partial)-p.started();
        double floor=0;
        if(victim && age>=23 && (!extra || age<52))
            floor=BodyslamTimeline.smooth((age-23)/5)*(extra?1-BodyslamTimeline.smooth((age-46)/6):1);
        if(extra && age>=114)floor=Math.max(floor,BodyslamTimeline.smooth(age-114));
        if(!extra && !victim && age>=28)floor=1;
        if(!victim && age>(extra?154:44))floor*=1-BodyslamTimeline.smooth((age-(extra?154:44))/(extra?8:4));
        if(floor<=0)return null;
        Vec3 feet=body.getPosition(partial);
        Vec3 base=ClientBodyslamState.renderedPosition(p,victim,partial);
        var hit=body.level().clip(new ClipContext(base.add(0,.36,0),base.add(0,-1.2,0),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,body));
        if(hit.getType()==HitResult.Type.MISS)return null;
        @SuppressWarnings("unchecked") var renderer=(net.minecraft.client.renderer.entity.EntityRenderer<LivingEntity>)(Object)Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(body);
        double rendererOffset=renderer.getRenderOffset(body,partial).y;
        return new BodyslamFloorContact(new Matrix4f(stack.last().pose()).invert(),hit.getLocation().y+.002-feet.y-offsetY-rendererOffset,floor);
    }

    public void plant(EntityModel<?> model,BodyslamRig.Frame frame,PoseStack stack,int light,int overlay,int tint){
        // Measure the actual bent-elbow mesh, skin overlays and rotated soles in feet-local space.
        var relative=new Matrix4f(inverseRoot).mul(stack.last().pose());
        var local=new PoseStack();
        local.mulPose(relative);
        var bounds=new Lowest();
        if(model instanceof PlayerModel<?> player && frame!=null)
            BodyslamRig.drawPosed(player,frame,local,bounds,light,overlay,tint);
        else model.renderToBuffer(local,bounds,light,overlay,tint);
        if(!Float.isFinite(bounds.y))return;
        float dy=(float)((groundOffset-bounds.y)*weight);
        var delta=relative.invert().transformDirection(0,dy,0,new Vector3f());
        stack.translate(delta.x,delta.y,delta.z);
    }

    private static final class Lowest implements VertexConsumer {
        float y=Float.POSITIVE_INFINITY;
        @Override public VertexConsumer addVertex(float x,float v,float z){y=Math.min(y,v);return this;}
        @Override public VertexConsumer setColor(int r,int g,int b,int a){return this;}
        @Override public VertexConsumer setUv(float u,float v){return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
