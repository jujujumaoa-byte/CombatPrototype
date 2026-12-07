package dev.combatprototype.client;

import dev.combatprototype.latency.OwnedMotionTrace;
import dev.combatprototype.network.MotionSourcePayload;
import java.util.ArrayDeque;
import java.util.Deque;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Owner-only native-physics shadow; never replays ticks or moves positions. */
@net.neoforged.fml.common.EventBusSubscriber(modid=dev.combatprototype.CombatMod.ID,value=net.neoforged.api.distmarker.Dist.CLIENT)
public final class ClientMotionState {
    private static final OwnedMotionTrace TRACE=new OwnedMotionTrace();
    private static LocalPlayer owner;
    private static net.minecraft.resources.ResourceLocation dimension;
    private static long epoch,tagged,applied,rejected,startedTick;
    private static String invalidated="none";
    private static int physicsFrames,cancelledFrames;
    private static double correctionError=-1,retainedHorizontal,retainedY,positionDelta,rejectedDelta=-1;
    private static MotionSourcePayload pending;
    private static boolean pendingCancelled;
    private static final Deque<Permit> PERMITS=new ArrayDeque<>();
    public static final class Frame {
        final Entity entity;final long source;boolean x,z,loaded;float speed=Float.NaN,friction=Float.NaN;
        Frame(Entity entity){this.entity=entity;source=TRACE.id();}
    }
    private static final Deque<Frame> MOVES=new ArrayDeque<>(),TRAVELS=new ArrayDeque<>();
    private static final class Permit {final Entity entity;final Vec3 value;boolean used,violated;Permit(Entity e,Vec3 v){entity=e;value=v;}}
    private static OwnedMotionTrace.Vector vector(Vec3 v){return new OwnedMotionTrace.Vector(v.x,v.y,v.z);}
    public static boolean local(Entity entity){return entity==Minecraft.getInstance().player;}
    private static void validate(){
        var mc=Minecraft.getInstance();var p=mc.player;var dim=mc.level==null?null:mc.level.dimension().location();long current=ClientParryClock.epoch();
        if(p!=owner||!java.util.Objects.equals(dim,dimension)||epoch!=current){TRACE.clear();pending=null;owner=p;dimension=dim;epoch=current;}
    }
    public static void receive(MotionSourcePayload data){
        validate();if(owner==null||!owner.getUUID().equals(data.player())||!data.dimension().equals(dimension)||data.epoch()!=epoch||epoch<=0||data.source()<=0)return;
        if(data.cancel()){
            if(pending!=null&&pending.source()==data.source()){pendingCancelled=true;return;}
            Vec3 before=owner.getDeltaMovement(),position=owner.position();
            var correction=TRACE.cancel(epoch,data.source(),vector(before));
            if(correction!=null){
                Vec3 next=new Vec3(correction.x(),correction.y(),correction.z());
                if(write(owner,next,()->owner.setDeltaMovement(next))&&next.equals(owner.getDeltaMovement())){
                    owner.hasImpulse=true;applied++;cancelledFrames=physicsFrames;
                    correctionError=next.distanceTo(owner.getDeltaMovement());retainedHorizontal=next.horizontalDistance();retainedY=next.y;
                    positionDelta=position.distanceTo(owner.position());
                }else rejected++;
            }else{rejected++;rejectedDelta=before.distanceTo(owner.getDeltaMovement());}
        }else if(Double.isFinite(data.x())&&Double.isFinite(data.y())&&Double.isFinite(data.z())){pending=data;pendingCancelled=false;}
    }
    public static void setter(Entity entity,Vec3 value){
        if(!local(entity))return;var permit=PERMITS.peek();
        if(permit!=null&&permit.entity==entity&&!permit.used&&permit.value.equals(value)){permit.used=true;return;}
        if(permit!=null)permit.violated=true;
        if(TRACE.active()&&Boolean.getBoolean("combatprototype.networkValidation")){
            invalidated=StackWalker.getInstance().walk(s->s.skip(1).limit(5).map(StackWalker.StackFrame::getMethodName).collect(java.util.stream.Collectors.joining("/")));
            com.mojang.logging.LogUtils.getLogger().debug("[MotionTrace] foreign setter {}",invalidated);
        }
        TRACE.foreignWrite();
    }
    private static boolean write(Entity entity,Vec3 value,Runnable original){
        Permit permit=new Permit(entity,value);PERMITS.push(permit);
        try{original.run();}finally{if(PERMITS.peek()==permit)PERMITS.pop();else PERMITS.remove(permit);}
        if(!permit.used||permit.violated){TRACE.clear();return false;}return true;
    }
    public static void affine(Entity entity,Vec3 next,Vec3 scale,Vec3 add,Runnable original){
        if(!local(entity)){original.run();return;}Vec3 before=entity.getDeltaMovement();
        if(write(entity,next,original))TRACE.affine(vector(before),vector(entity.getDeltaMovement()),vector(scale),vector(add));
    }
    public static void add(Entity entity,Vec3 next,Runnable original){affine(entity,next,new Vec3(1,1,1),next.subtract(entity.getDeltaMovement()),original);}
    public static void threshold(Entity entity,Vec3 next,Runnable original){
        if(!local(entity)){original.run();return;}Vec3 before=entity.getDeltaMovement();
        if(write(entity,next,original))TRACE.threshold(vector(before),vector(entity.getDeltaMovement()));
    }
    public static void nativePacket(Entity entity,Vec3 next,Runnable original){
        if(!local(entity)){original.run();return;}validate();var tag=pending;pending=null;
        boolean matched=tag!=null&&tag.x()==next.x&&tag.y()==next.y&&tag.z()==next.z;
        if(matched&&pendingCancelled){pendingCancelled=false;applied++;return;}
        Vec3 before=entity.getDeltaMovement();boolean known=write(entity,next,original);
        if(matched&&known){TRACE.begin(epoch,tag.source(),vector(before),vector(entity.getDeltaMovement()));tagged++;physicsFrames=0;startedTick=ClientParryClock.inputTick();}else TRACE.clear();
    }
    public static Frame beginMove(Entity entity){if(!local(entity))return null;var f=new Frame(entity);MOVES.push(f);return f;}
    public static void endMove(Frame frame){if(frame!=null){if(MOVES.peek()==frame)MOVES.pop();else MOVES.remove(frame);}}
    public static void collision(Entity entity,Vec3 attempted,Vec3 resolved){var f=MOVES.peek();if(f!=null&&f.entity==entity){f.x=!net.minecraft.util.Mth.equal(attempted.x,resolved.x);f.z=!net.minecraft.util.Mth.equal(attempted.z,resolved.z);}}
    public static void collisionWrite(Entity entity,Vec3 next,Runnable original){var f=MOVES.peek();if(f==null||f.entity!=entity){original.run();return;}affine(entity,next,new Vec3(f.x?0:1,1,f.z?0:1),Vec3.ZERO,original);}
    public static void speed(Entity entity,float speed){var f=MOVES.peek();if(f!=null&&f.entity==entity)f.speed=speed;}
    public static void speedWrite(Entity entity,Vec3 next,Runnable original){var f=MOVES.peek();if(f==null||f.entity!=entity||!Float.isFinite(f.speed)){original.run();return;}affine(entity,next,new Vec3(f.speed,1,f.speed),Vec3.ZERO,original);}
    public static Frame beginTravel(Entity entity){if(!local(entity))return null;var f=new Frame(entity);TRAVELS.push(f);return f;}
    public static void endTravel(Frame frame){if(frame!=null){
        if(TRACE.active()&&TRACE.id()==frame.source&&frame.entity==owner)physicsFrames++;
        if(TRAVELS.peek()==frame)TRAVELS.pop();else TRAVELS.remove(frame);
    }}
    public static void ground(Entity entity,float blockFriction){
        var f=TRAVELS.peek();if(f!=null&&f.entity==entity){f.friction=entity.onGround()?blockFriction*.91F:.91F;f.loaded=entity.level().hasChunkAt(entity.getBlockPosBelowThatAffectsMyMovement());}
    }
    public static void groundWrite(LivingEntity entity,Vec3 next,Runnable original){
        var f=TRAVELS.peek();if(f==null||f.entity!=entity||!Float.isFinite(f.friction)||entity.onClimbable()||entity.getInBlockState().is(Blocks.POWDER_SNOW)){original.run();return;}
        Vec3 before=entity.getDeltaMovement();double sx=entity.shouldDiscardFriction()?1:f.friction;
        double sy=entity.shouldDiscardFriction()?1:(double).98F;
        if(entity.hasEffect(MobEffects.LEVITATION))sy*=.8;else if(!f.loaded)sy=0;
        Vec3 scale=new Vec3(sx,sy,sx),add=next.subtract(before.multiply(scale));
        if(Math.abs(add.x)>1e-10||Math.abs(add.z)>1e-10){original.run();return;}
        affine(entity,next,scale,new Vec3(0,add.y,0),original);
    }
    public static long tagged(){return tagged;}
    public static long applied(){return applied;}
    public static long rejected(){return rejected;}
    public static String invalidated(){return invalidated;}
    public static int physicsFrames(){return physicsFrames;}
    public static dev.combatprototype.network.NetworkValidationReplyPayload.MotionEvidence evidence(long startTagged,long startApplied,long startRejected,int interventions){
        return new dev.combatprototype.network.NetworkValidationReplyPayload.MotionEvidence(tagged-startTagged,applied-startApplied,rejected-startRejected,physicsFrames,cancelledFrames,interventions,correctionError,retainedHorizontal,retainedY,positionDelta,rejectedDelta);
    }
    /** Clear observations only; a test boundary must not change actual movement ownership. */
    public static void resetEvidence(){invalidated="none";cancelledFrames=0;correctionError=rejectedDelta=-1;retainedHorizontal=retainedY=positionDelta=0;}
    @net.neoforged.bus.api.SubscribeEvent public static void tick(net.neoforged.neoforge.client.event.ClientTickEvent.Post event){validate();if(TRACE.active()&&ClientParryClock.inputTick()-startedTick>100)TRACE.clear();}
    @net.neoforged.bus.api.SubscribeEvent public static void logout(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event){clear();}
    @net.neoforged.bus.api.SubscribeEvent public static void clone(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.Clone event){clear();}
    public static void clear(){TRACE.clear();pending=null;owner=null;dimension=null;epoch=0;MOVES.clear();TRAVELS.clear();PERMITS.clear();tagged=applied=rejected=0;physicsFrames=0;resetEvidence();}
    private ClientMotionState(){}
}
