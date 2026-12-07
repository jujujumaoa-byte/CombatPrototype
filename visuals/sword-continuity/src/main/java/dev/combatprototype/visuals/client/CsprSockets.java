package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.combatprototype.network.AxeVisualPayload.Phase;
import dev.combatprototype.network.MeleeVisualPayload.Move;
import dev.combatprototype.visuals.VisualsMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.Map;
import java.util.WeakHashMap;

/** Samples the same post-animation hand transform used by equipped items, in canonical CSPR-v1 pixels. */
@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class CsprSockets extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
    private enum Tip { FIST, BLADE, EDGE, GUARD }
    private record Basis(AbstractClientPlayer actor,PoseStack stack,Matrix4f inverse,Matrix4f root,float partial,Vec3 origin,Tip tip){}
    private record Sample(int at,Tip tip,Vec3 world){}
    private static final Map<AbstractClientPlayer,Sample> last=new WeakHashMap<>();
    private static Basis frame;
    public static long sources, marks;
    private CsprSockets(PlayerRenderer renderer){super(renderer);}
    @SubscribeEvent public static void setup(EntityRenderersEvent.AddLayers e){for(var skin:e.getSkins())if(e.getSkin(skin) instanceof PlayerRenderer pr)pr.addLayer(new CsprSockets(pr));}
    private static Tip active(AbstractClientPlayer p){
        Move m=CsprMelee.swing(p);if(m!=null)return m==Move.SWORD?Tip.BLADE:Tip.FIST;
        var axe=CsprAxe.posePhase(p);
        if(axe==Phase.CHOP || axe==Phase.TRIAL_CHOP || axe==Phase.COUNTER_CLEAVE || axe==Phase.TRIAL_COUNTER_CLEAVE)return Tip.EDGE;
        if(axe==Phase.PERFECT || axe==Phase.BLOCK || axe==Phase.READY)return Tip.GUARD;
        var s=ClientEffects.STATES.get(p.getUUID());if(s!=null&&s.slashToken>0&&!s.frozen&&!s.held&&s.stun<=0){
            var pose=ClientEffects.swordPose(p.getUUID(),0);if(pose!=null&&pose.stage()==SwordChargePose.Stage.SLASH)return Tip.BLADE;}
        return null;
    }
    @EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
    public static final class Hooks {
        @SubscribeEvent(priority=EventPriority.LOWEST) public static void before(RenderPlayerEvent.Pre e){
            SlamBodyLight.before(e);
            frame=null;if(!(e.getEntity() instanceof AbstractClientPlayer p) || !p.isAlive() || p.isInvisible() || p.isSpectator() || !VisualConfig.ANIMATIONS.get() || VisualConfig.PARTICLE_BUDGET.get()==0)return;
            var tip=active(p);
            if(tip==null && CsprMelee.cutting(p,e.getPartialTick()))tip=Tip.BLADE;
            if(tip==null)return;
            var camera=Minecraft.getInstance().gameRenderer.getMainCamera();if(camera.getPosition().distanceToSqr(p.position())>40*40)return;
            var origin=p.getPosition(e.getPartialTick()).add(e.getRenderer().getRenderOffset(p,e.getPartialTick()));
            frame=new Basis(p,e.getPoseStack(),new Matrix4f(e.getPoseStack().last().pose()).invert(),new Matrix4f(e.getPoseStack().last().pose()),e.getPartialTick(),origin,tip);
        }
        @SubscribeEvent public static void after(RenderPlayerEvent.Post e){if(frame!=null&&e.getPoseStack()==frame.stack)frame=null;}
        @SubscribeEvent public static void leave(ClientPlayerNetworkEvent.LoggingOut e){frame=null;last.clear();SlamBodyLight.clear();ViewBladeTrace.clear();}
    }
    public static void blade(AbstractClientPlayer player,net.minecraft.world.item.ItemStack item,net.minecraft.world.item.ItemDisplayContext context,
                      boolean left,PoseStack stack,MultiBufferSource buffers) {
        if(Boolean.getBoolean("combatprototype.auditBlade") && CsprMelee.authoredSword(player) && player!=Minecraft.getInstance().player){
            var bone=com.zigythebird.playeranim.api.PlayerAnimationAccess.getPlayerAnimManager(player).get3DTransform(new com.zigythebird.playeranimcore.bones.PlayerAnimBone(left?"left_arm":"right_arm"));
            var basis=new Matrix4f(com.mojang.blaze3d.systems.RenderSystem.getProjectionMatrix()).mul(com.mojang.blaze3d.systems.RenderSystem.getModelViewMatrix()).mul(stack.last().pose());
            var numbers=new float[16];basis.get(numbers);
            System.out.println("BLADE_BASIS "+player.tickCount+" "+bone.rotX+" "+bone.rotY+" "+bone.rotZ+" "+java.util.Arrays.toString(numbers));
        }
        var f=frame;
        if(f==null || f.actor!=player || f.stack!=stack || (f.tip!=Tip.BLADE && f.tip!=Tip.EDGE)){
            ViewBladeTrace.endWorld(player);
            return;
        }
        ViewBladeTrace.drawWorld(player,item,context,left,stack,buffers,f.partial,f.inverse,f.root);
    }
    static Vec3 edgeOr(AbstractClientPlayer p,Vec3 fallback){var s=last.get(p);return s!=null&&(s.tip==Tip.GUARD||s.tip==Tip.EDGE)&&Math.abs(s.at-p.tickCount)<=2 ? s.world:fallback;}
    @Override public void render(PoseStack stack,MultiBufferSource ignored,int light,AbstractClientPlayer p,float walk,float stride,float partial,float age,float yaw,float pitch){
        SlamBodyLight.draw(p,getParentModel(),stack,ignored,partial);
        var seal=dev.combatprototype.visuals.domain.DomainPresentation.sign(p,partial);
        if(seal!=null && !seal.garden())ContactFlash.eye(getParentModel(),stack,ignored,seal.weight());
        var f=frame;if(f==null || f.actor!=p || f.stack!=stack)return;
        var old=last.get(p);if(old!=null && old.at==p.tickCount && old.tip==f.tip)return;
        stack.pushPose();
        try{
            getParentModel().translateToHand(p.getMainArm(),stack);
            // Authoring axes to ModelPart: (x,-z,y); offsets include grip parent, in sixteenths.
            float y,z;switch(f.tip){case FIST->{y=9;z=-1.2f;}case BLADE->{y=2.5f;z=-13;}default->{y=4.5f;z=-9;}}
            var local=new Matrix4f(f.inverse).mul(stack.last().pose()).transformPosition(0,y/16,z/16,new Vector3f());
            if(!local.isFinite()||local.lengthSquared()>25*p.getScale()*p.getScale())return;
            Vec3 pos=f.origin.add(local.x,local.y,local.z);last.put(p,new Sample(p.tickCount,f.tip,pos));sources++;
            if(f.tip==Tip.FIST && old!=null && old.tip==Tip.FIST && p.tickCount-old.at==1) {
                double distance=old.world.distanceToSqr(pos);
                if(distance>=.0009 && distance<=2.25 && CombatAccents.fistDot(pos)) marks++;
            }
        }finally{stack.popPose();}
    }
}
