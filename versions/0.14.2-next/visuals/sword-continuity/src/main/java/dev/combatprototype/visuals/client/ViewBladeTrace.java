package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.combatprototype.network.MeleeVisualPayload.Move;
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

/** Very short viewmodel-space arc. Uses actual baked sprite vertices and the actual equipped-item matrix. */
public final class ViewBladeTrace {
    private record Ends(Vector3f tip,Vector3f base){}
    private record Shot(int t,Ends ends){}
    private static final RenderType LAYER=RenderType.entityTranslucent(ResourceLocation.fromNamespaceAndPath("combatprototype","susanoo/susanoo_white.png"));
    private static final Map<BakedModel,Ends> edges=new WeakHashMap<>();
    private static AbstractClientPlayer actor; private static BakedModel previousModel; private static boolean previousLeft;
    private static Shot previous,current;
    public static long quads, candidates, sampled;
    private static Ends geometry(BakedModel m){
        float min=Float.POSITIVE_INFINITY,max=Float.NEGATIVE_INFINITY;Vector3f tip=new Vector3f(),base=new Vector3f();
        for(var q:m.getQuads(null,null,RandomSource.create(42))){int[] a=q.getVertices();int stride=a.length/4;if(stride<3)continue;
            for(int i=0;i<4;i++){int n=i*stride;float x=Float.intBitsToFloat(a[n]),y=Float.intBitsToFloat(a[n+1]),z=Float.intBitsToFloat(a[n+2]);
                if(!Float.isFinite(x+y+z)||Math.abs(z-.5f)>.20f)continue;
                float d=x+y;if(d>max){max=d;tip.set(x,y,z);}if(d<min){min=d;base.set(x,y,z);}}}
        if(max-min<.45f)return new Ends(null,null);
        return new Ends(tip,new Vector3f(tip).lerp(base,.12f)); // Only the outer 12% of the blade leaves light.
    }
    public static void draw(AbstractClientPlayer p,ItemStack item,ItemDisplayContext context,boolean left,PoseStack stack,MultiBufferSource buffers,float partial){
        var mc=Minecraft.getInstance();
        if(p!=mc.player || !mc.options.getCameraType().isFirstPerson() || !VisualConfig.FIRST_PERSON.get() || !VisualConfig.ANIMATIONS.get() || VisualConfig.PARTICLE_BUDGET.get()<12){clear();return;}
        boolean axe=CsprAxe.posePhase(p)==Phase.CHOP;var sword=ClientEffects.swordPose(p.getUUID(),partial);
        if(!axe && CsprMelee.swing(p)!=Move.SWORD && (sword==null || sword.stage()!=SwordChargePose.Stage.SLASH)){clear();return;}
        var m=mc.getItemRenderer().getModel(item,p.level(),p,p.getId()+context.ordinal());
        candidates++;
        if(m.isCustomRenderer()){clear();return;} // Custom renderers own their geometry.
        var e=edges.computeIfAbsent(m,ViewBladeTrace::geometry);if(e.tip==null){clear();return;}
        sampled++;
        if(previousModel!=m||actor!=p||previousLeft!=left||current!=null && Math.abs(current.t-p.tickCount)>1)clear();
        previousModel=m;actor=p;previousLeft=left;
        stack.pushPose();Ends now;
        try {
            m.getTransforms().getTransform(context).apply(left,stack);stack.translate(-.5,-.5,-.5);
            var matrix=stack.last().pose();now=new Ends(matrix.transformPosition(new Vector3f(e.tip)),matrix.transformPosition(new Vector3f(e.base)));
        }finally{stack.popPose();}
        if(current==null||current.t!=p.tickCount)previous=current;current=new Shot(p.tickCount,now);
        if(previous==null)return;float d=previous.ends.tip.distanceSquared(now.tip);if(d<.00004f || d>.27f)return;
        var vc=buffers.getBuffer(LAYER);int col=axe?0xffd697:0xa6dafa;
        vertex(vc,previous.ends.tip,col,12);vertex(vc,previous.ends.base,col,3);vertex(vc,now.base,col,16);vertex(vc,now.tip,col,75);quads++;
    }
    private static void vertex(VertexConsumer v,Vector3f a,int rgb,int alpha){
        v.addVertex(a.x,a.y,a.z).setColor(rgb>>16,(rgb>>8)&255,rgb&255,alpha).setUv(.5f,.5f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0,0,1);
    }
    static void clear(){actor=null;previousModel=null;previous=null;current=null;}
    private ViewBladeTrace(){}
}
