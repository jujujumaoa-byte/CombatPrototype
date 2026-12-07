package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.combatprototype.attack.ContactCue.Kind;
import dev.combatprototype.client.bodyslam.BodyslamRig;
import dev.combatprototype.visuals.FxPayload;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.*;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix3f;

/** Client-side pose samples and a single signed camera displacement per authenticated contact. */
public final class ImpactFeel {
    private static ClientLevel level;
    private static final Map<UUID, Hold> holds = new HashMap<>();
    private static final Map<UUID, Long> stagger = new HashMap<>();
    private static final ArrayDeque<Pulse> pulses = new ArrayDeque<>();
    private record Pulse(long tick, Vec3 axis, double amplitude, double length) {}
    private static final class Hold {
        long until;
        Matrix4f world, basis;
        Matrix3f normal, normalBasis;
        Vec3 eye;
        float[] elbows;
        BodyslamRig.Frame rig;
        final Map<ModelPart,PartPose> pose=new IdentityHashMap<>();
        final Map<ModelPart,PartPose> restore=new IdentityHashMap<>();
        Hold(long until){this.until=until;}
    }
    private static long clock() {
        var current=Minecraft.getInstance().level;
        if(current!=level){holds.clear();stagger.clear();pulses.clear();level=current;}
        return current==null?0:current.getGameTime();
    }
    public static void tick(){
        long now=clock();
        holds.values().removeIf(h->now>=h.until);
        stagger.values().removeIf(t->now-t>=15);
        pulses.removeIf(p->now-p.tick>=p.length);
    }
    private static Hold held(UUID id){
        long now=clock();var h=holds.get(id);return h!=null && h.until>now?h:null;
    }
    public static void pair(UUID a,UUID b,int ticks) {
        if(!VisualConfig.ANIMATIONS.get() || ticks<=0)return;
        long end=clock()+ticks;
        for(var id:new UUID[]{a,b})if(id!=null && !id.equals(new UUID(0,0))){
            var previous=held(id);
            if(previous==null)holds.put(id,new Hold(end));else previous.until=Math.max(previous.until,end);
        }
    }
    public static void dispatch(Entity actor,PoseStack stack,double x,double y,double z,float partial){
        var h=held(actor.getUUID());if(h==null)return;
        h.basis=new Matrix4f(stack.last().pose());h.normalBasis=new Matrix3f(stack.last().normal());
        h.eye=Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
    }
    public static void pose(Entity actor,EntityModel<?> model,PoseStack stack,float fractional){
        long now=clock();var h=held(actor.getUUID());
        if(h==null){
            var at=stagger.get(actor.getUUID());if(at==null)return;
            double t=now-at+fractional-3;
            if(t>=0 && t<12)stack.mulPose(Axis.ZP.rotationDegrees((float)(11*Math.sin((t+.4)*.89)*Math.exp(-.19*t))));
            return;
        }
        if(h.basis!=null){
            if(h.world==null){
                h.world=new Matrix4f().translation((float)h.eye.x,(float)h.eye.y,(float)h.eye.z)
                    .mul(new Matrix4f(h.basis).invert()).mul(stack.last().pose());
                h.normal=new Matrix3f(h.normalBasis).invert().mul(stack.last().normal());
            }else{
                stack.last().pose().set(h.basis).translate(-(float)h.eye.x,-(float)h.eye.y,-(float)h.eye.z).mul(h.world);
                stack.last().normal().set(h.normalBasis).mul(h.normal);
            }
        }
        Iterable<ModelPart> parts;
        if(model instanceof PlayerModel<?> p)parts=BodyslamRig.parts(p);
        else if(model instanceof HierarchicalModel<?> m)parts=m.root().getAllParts().toList();
        else if(model instanceof HumanoidModel<?> m)parts=List.of(m.head,m.hat,m.body,m.leftArm,m.rightArm,m.leftLeg,m.rightLeg);
        else if(model instanceof dev.combatprototype.visuals.domain.mixin.ImpactAgeableParts m){
            for(var part:m.impactHeads())capture(h,part);
            for(var part:m.impactBody())capture(h,part);
            return;
        }else return;
        for(var part:parts)capture(h,part);
    }
    private static void capture(Hold h,ModelPart part){
        PartPose incoming=part.storePose(), first=h.pose.putIfAbsent(part,incoming);
        if(first!=null){h.restore.put(part,incoming);part.loadPose(first);}
    }
    public static void restore(Entity actor){
        var h=held(actor.getUUID());if(h!=null){h.restore.forEach(ModelPart::loadPose);h.restore.clear();}
    }
    public static float[] elbows(UUID id,float right,float left){
        var h=held(id);if(h==null)return null;
        if(h.elbows==null)h.elbows=new float[]{right,left};
        return h.elbows;
    }
    public static BodyslamRig.Frame rig(UUID id,BodyslamRig.Frame frame){
        var h=held(id);if(h==null || frame==null)return frame;
        if(h.rig==null)h.rig=frame;
        return h.rig;
    }
    static void pulse(UUID actor,UUID target,Vec3 at,Vec3 direction,double amplitude,double length) {
        if(!VisualConfig.TRIAL_EFFECTS.get())return;
        var mc=Minecraft.getInstance();long now=clock();if(mc.player==null || level==null)return;
        boolean involved=mc.player.getUUID().equals(actor)||mc.player.getUUID().equals(target);
        double distance=mc.gameRenderer.getMainCamera().getPosition().distanceTo(at);
        if(distance>22 || (!involved && distance>10))return;
        double atten=involved?1:Math.max(0,1-distance/10)*.55;
        if(VisualConfig.REDUCED_FLASH.get())atten*=.36;
        if(pulses.size()>=8)pulses.removeFirst();
        pulses.add(new Pulse(now,direction.normalize(),amplitude*atten,length));
    }
    public static Vec3 camera(float partial){
        double now=clock()+partial;Vec3 d=Vec3.ZERO;
        for(var p:pulses){
            double t=now-p.tick;if(t<0||t>=p.length)continue;
            double u=t/p.length;
            double impulse=3.0*Math.sin(2*Math.PI*u)*Math.exp(-4.6*u)*(1-u);
            d=d.add(p.axis.scale(p.amplitude*impulse));
        }
        double size=d.length();return size>.20?d.scale(.20/size):d;
    }
    public static void slam(dev.combatprototype.network.BodyslamStatePayload frame,boolean ground){
        pair(frame.caster(),frame.target(),ground?3:2);
        if(ground)pulse(frame.caster(),frame.target(),frame.impact(),new Vec3(0,-1,0),.17,5.6);
    }
    static void receive(FxPayload fx,Entity actor,Vec3 at){
        if(fx.a()<0 || fx.a()>=Kind.values().length)return;
        Kind kind=Kind.values()[fx.a()];
        if(kind==Kind.GROUND || kind==Kind.HEAD)return; // Both bodies use the core interpolation clock.
        UUID id=fx.uuid(), other=fx.targetUuid();
        Vec3 ahead=Vec3.directionFromRotation(0,fx.yaw());
        int ticks=switch(kind){case JAB->1;case PARRY,HEAD,CHARGED->2;case CLEAVE,GROUND->3;default->0;};
        pair(id,other,ticks);
        if(kind==Kind.JAB && fx.b()!=0)CombatScreenFx.contact(at,"blackflash");
        if(kind==Kind.WALL)CombatScreenFx.contact(at,"wall");
        if(kind==Kind.JAB)FxSounds.play("sfx_combo_hit_1",at,.63f,1.19f);
        if(kind==Kind.CLEAVE)stagger.put(other,clock());
        if(kind==Kind.WALL){FxSounds.play("sfx_punch_wall_collision_heavy",at,.87f);FxParticles.wall(at,fx.yaw());}
        Vec3 outward=new Vec3(-ahead.z,.85,ahead.x);
        if(actor instanceof net.minecraft.world.entity.LivingEntity living && living.getMainArm()==net.minecraft.world.entity.HumanoidArm.LEFT)
            outward=new Vec3(ahead.z,.85,-ahead.x);
        switch(kind){
            case CHARGED->pulse(id,other,at,ahead,.124,4.1);
            case PARRY->pulse(id,other,at,outward,.09,3.6);
            case GROUND->pulse(id,other,at,new Vec3(0,-1,0),.17,5.6);
            case WALL->pulse(id,other,at,ahead.add(0,-.35,0),.061,6.5);
            default->{}
        }
        if(kind==Kind.JAB || kind==Kind.PARRY || kind==Kind.BLOCK)
            ContactFlash.add(kind,at,fx.yaw(),fx.b()!=0,kind==Kind.JAB?ExpansionEffects.entity(fx.targetId(),fx.targetUuid()):actor);
    }
    private ImpactFeel(){}
}
