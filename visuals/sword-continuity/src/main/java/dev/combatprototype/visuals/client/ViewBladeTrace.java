package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;
import dev.combatprototype.network.AxeVisualPayload.Phase;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3f;
import java.util.Map;
import java.util.WeakHashMap;

/** Tapered light strip sampled from the baked edge in the actual held-item render pass. */
public final class ViewBladeTrace {
    private record Ends(Vector3f tip,Vector3f base){}
    private record Shot(int t,Ends ends){}
    private static final RenderType LAYER=RenderType.entityTranslucent(ResourceLocation.fromNamespaceAndPath("combatprototype","textures/effect/v2_blade.png"));
    private static final Map<BakedModel,Ends> edges=new WeakHashMap<>();
    private static final Map<BakedModel,Ends> axeEdges=new WeakHashMap<>();
    private static final class Trail {
        BakedModel model;
        boolean left;
        Shot previous,current;
    }
    private static final Map<AbstractClientPlayer,Trail> world = new WeakHashMap<>();
    private static final Map<AbstractClientPlayer,Trail> view = new WeakHashMap<>();
    public static long quads, candidates, sampled;
    private static Ends geometry(BakedModel model,boolean axe){
        var contour=new java.util.ArrayList<Vector3f>();
        float min=Float.POSITIVE_INFINITY,max=Float.NEGATIVE_INFINITY;
        for(var face:model.getQuads(null,null,RandomSource.create(42))){
            if(face.getDirection().getAxis()==net.minecraft.core.Direction.Axis.Z)continue;
            int[] data=face.getVertices();int stride=data.length/4;
            for(int index=0;index<data.length;index+=stride){
                var point=new Vector3f(Float.intBitsToFloat(data[index]),Float.intBitsToFloat(data[index+1]),Float.intBitsToFloat(data[index+2]));
                if(!point.isFinite())continue;
                float length=point.x+point.y;min=Math.min(min,length);max=Math.max(max,length);contour.add(point);
            }
        }
        if(max-min<.45f)return new Ends(null,null);
        float distal=max-(max-min)*(axe?.16f:.025f),proximal=max-(max-min)*(axe?.40f:.55f);
        Vector3f tip=null,heel=null;float peak=-Float.MAX_VALUE,base=-Float.MAX_VALUE;
        for(var point:contour){
            float along=point.x+point.y,outer=point.y-point.x;
            if(along>=distal && outer>peak){tip=point;peak=outer;}
            if(along>=proximal && along<distal){float score=outer-(along-proximal)*.8f;if(score>base){base=score;heel=point;}}
        }
        return tip==null||heel==null?new Ends(null,null):new Ends(tip,heel);
    }
    public static void draw(AbstractClientPlayer p,ItemStack item,ItemDisplayContext context,boolean left,PoseStack stack,MultiBufferSource buffers,float partial){
        var mc=Minecraft.getInstance();
        if(p!=mc.player || !mc.options.getCameraType().isFirstPerson() || !VisualConfig.FIRST_PERSON.get()){
            view.remove(p);return;
        }
        sample(view,p,item,context,left,stack,buffers,partial,null,null);
    }
    static void endWorld(AbstractClientPlayer p){world.remove(p);}
    static void drawWorld(AbstractClientPlayer p,ItemStack item,ItemDisplayContext context,boolean left,
                          PoseStack stack,MultiBufferSource buffers,float partial,Matrix4f inverse,Matrix4f root){
        sample(world,p,item,context,left,stack,buffers,partial,inverse,root);
    }
    private static void sample(Map<AbstractClientPlayer,Trail> trails, AbstractClientPlayer p,ItemStack item,
                               ItemDisplayContext context,boolean left,PoseStack stack,MultiBufferSource buffers,
                               float partial,Matrix4f inverse,Matrix4f root){
        if(!VisualConfig.ANIMATIONS.get() || VisualConfig.PARTICLE_BUDGET.get()==0 || !BladeStroke.cutting(p,partial)){
            trails.remove(p);return;
        }
        var model=Minecraft.getInstance().getItemRenderer().getModel(item,p.level(),p,p.getId()+context.ordinal());
        candidates++;
        if(model.isCustomRenderer()){trails.remove(p);return;}
        boolean axe=dev.combatprototype.defense.AxeDefense.isAxe(item);
        var edge=(axe?axeEdges:edges).computeIfAbsent(model,key->geometry(key,axe));
        if(edge.tip==null){trails.remove(p);return;}
        sampled++;
        var trail=trails.computeIfAbsent(p,ignored->new Trail());
        if(trail.model!=model || trail.left!=left || trail.current!=null && Math.abs(p.tickCount-trail.current.t)>1){
            trail.previous=null;trail.current=null;trail.model=model;trail.left=left;
        }
        stack.pushPose();
        Ends now;
        try {
            model.getTransforms().getTransform(context).apply(left,stack);
            stack.translate(-.5,-.5,-.5);
            Matrix4f matrix=stack.last().pose();
            // The previous edge is stored in actor space so camera movement cannot paint a false sweep.
            if(inverse!=null)matrix=new Matrix4f(inverse).mul(matrix);
            now=new Ends(matrix.transformPosition(new Vector3f(edge.tip)),matrix.transformPosition(new Vector3f(edge.base)));
        }finally{stack.popPose();}
        if(trail.current==null || trail.current.t!=p.tickCount)trail.previous=trail.current;
        trail.current=new Shot(p.tickCount,now);
        if(trail.previous==null)return;
        var old=trail.previous.ends;
        float d=old.tip.distanceSquared(now.tip);
        if(d<.00004f || d>(root==null?.6f:3f))return;
        var vc=buffers.getBuffer(LAYER);
        var phase=CsprAxe.posePhase(p);
        boolean heavy=axe && (phase==dev.combatprototype.network.AxeVisualPayload.Phase.COUNTER_CLEAVE || phase==dev.combatprototype.network.AxeVisualPayload.Phase.TRIAL_COUNTER_CLEAVE);
        int color=heavy?0x8C3B16:axe?0xa2acb4:0xd1c7ff;
        float width=heavy?1.42f:1f;
        vertex(vc,root,old.tip,color,heavy?109:38,0,0);
        vertex(vc,root,new Vector3f(old.tip).lerp(old.base,heavy?width:.46f),color,heavy?108:16,0,1);
        vertex(vc,root,new Vector3f(now.tip).lerp(now.base,width),heavy?0xC16D35:color,heavy?162:72,1,1);
        vertex(vc,root,now.tip,heavy?0xFFD89B:0xeaf7ff,heavy?245:174,1,0);
        quads++;
    }
    private static void vertex(VertexConsumer v,Matrix4f root,Vector3f position,int rgb,int alpha,float time,float span){
        var a=root==null?position:root.transformPosition(new Vector3f(position));
        v.addVertex(a.x,a.y,a.z).setColor(rgb>>16,(rgb>>8)&255,rgb&255,alpha).setUv(time,span).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0,0,1);
    }
    static void clear(){view.clear();world.clear();}
    private ViewBladeTrace(){}
}
