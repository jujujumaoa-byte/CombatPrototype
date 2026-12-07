package dev.combatprototype.visuals.client;

import dev.combatprototype.client.ClientFinisherTimelineEvent;
import dev.combatprototype.network.FinisherStatePayload;
import dev.combatprototype.visuals.VisualsMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.joml.Vector3f;

/** Short, world-space marks. Each call observes a confirmed milestone; no timers, gameplay entities or camera control. */
@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
public final class CombatAccents {
    private static final DustParticleOptions CRIMSON=dust(.79f,.04f,.09f,.60f), CHAR=dust(.13f,.06f,.12f,.78f);
    private static final DustParticleOptions COOL=dust(.38f,.73f,.9f,.45f), PEARL=dust(.88f,.96f,1f,.52f), GOLD=dust(1f,.78f,.35f,.52f);
    private static long budgetTick=Long.MIN_VALUE; private static ClientLevel owner; private static int used;
    public static long perfect,steps,strongBlack,otherBlack,bladeNodes,settlements;
    private static DustParticleOptions dust(float r,float g,float b,float size){return new DustParticleOptions(new Vector3f(r,g,b),size);}
    static boolean dot(Vec3 at,DustParticleOptions color){
        var mc=Minecraft.getInstance();var level=mc.level;if(level==null || mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(at)>40*40)return false;
        if(owner!=level || budgetTick!=level.getGameTime()){owner=level;budgetTick=level.getGameTime();used=0;}
        int max=Math.min(32,(VisualConfig.PARTICLE_BUDGET.get()+3)/4);
        if(used>=max)return false;
        used++;level.addParticle(color,at.x,at.y,at.z,0,0,0);return true;
    }
    static boolean bladeDot(Vec3 at,boolean axe){return dot(at,axe?GOLD:COOL);}
    static boolean fistDot(Vec3 at){return dot(at,PEARL);}
    static void bone(Vec3 at,float yaw){
        Vec3 n=Vec3.directionFromRotation(0,yaw),side=new Vec3(-n.z,0,n.x);
        for(int i=-3;i<=3;i++){double t=i/3.;dot(at.add(side.scale(.32*t)).add(0,.16*(1-t*t),0),i==0?PEARL:COOL);}
    }
    static void black(Vec3 at,float yaw,boolean lead){
        if(lead)strongBlack++;else otherBlack++;
        Vec3 axis=Vec3.directionFromRotation(0,yaw).normalize(), side=new Vec3(-axis.z,0,axis.x);
        for(int i=0;i<(lead?8:3);i++){double d=(i+1)/(lead?8.:3.);
            Vec3 point=at.add(axis.scale((d-.3)*.58)).add(side.scale((i%2==0?1:-1)*d*(lead?.36:.20))).add(0,.23*d,0);
            dot(point,(i&1)==0?CRIMSON:CHAR);}
    }
    static void step(Vec3 feet,float yaw,float distance,boolean reward){
        Vec3 forward=Vec3.directionFromRotation(0,yaw),side=new Vec3(-forward.z,0,forward.x);
        if(!reward){steps++;if(distance<.05)return;
            for(int i=0;i<5;i++){double t=(i+.5)/5;dot(feet.add(forward.scale(Math.min(distance,2)*t)).add(side.scale((1-t)*.08)).add(0,.055,0),COOL);}
            return;
        }
        perfect++;Vec3 at=feet.add(0,.98,0).add(forward.scale(.26));
        for(int i=-3;i<=3;i++){double d=i/3.;dot(at.add(side.scale(.42*d)).add(0,.12*(1-d*d),0),i==0?GOLD:PEARL);}
        var level=Minecraft.getInstance().level;
        if(level!=null && VisualConfig.SOUNDS.get())level.playLocalSound(at.x,at.y,at.z,SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.PLAYERS,
                (float)(.37*VisualConfig.VOLUME.get()),1.46f,false);
    }
    // The base renderer and this short tracer use the same exported sword slot and the same target-local axes.
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void swords(ClientFinisherTimelineEvent event){
        var p=event.data();boolean thrust=p.stage()==FinisherStatePayload.THRUST, slash=p.stage()==FinisherStatePayload.SLASH;
        if(!thrust&&!slash&&p.stage()!=FinisherStatePayload.DAMAGE)return;
        var f=ExpansionEffects.FINISHERS.get(p.actorUuid());
        if(f==null || f.begin.token()!=p.token() || f.sequence!=p.sequence() || f.ended>=0)return;
        if(!thrust&&!slash){if(p.healthLoss()>0){settlements++;var target=ExpansionEffects.entity(p.targetId(),p.targetUuid());
            Vec3 center=f.last.add(0,target==null?1:target.getBbHeight()*.55,0);
            for(int i=0;i<8;i++){double a=Math.PI*i/4;dot(center.add(.38*Math.cos(a),.06*(i%2),.38*Math.sin(a)),PEARL);}}return;}
        int index=p.swordIndex();var slots=VisualAssets.finisherTrack.getAsJsonArray("slots");
        if(slots==null || index<0 || index>=Math.min(4,slots.size()))return;
        var keys=slots.get(index).getAsJsonObject().getAsJsonArray("keyframes");if(keys==null||keys.isEmpty())return;
        double time=VisualTiming.finisher(p.stage(),index,p.duration(),0);bladeNodes++;
        for(int i=0;i<5;i++){var a=SwordTrack.sample(keys,time+i*.018);if(a[6]<=0||a[7]<=.005f)continue;
            var v=new Vec3(a[0],a[1],a[2]).yRot((float)Math.toRadians(-f.yaw));dot(f.last.add(v),thrust?COOL:PEARL);}
    }
    @SubscribeEvent public static void logout(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut e){owner=null;used=0;budgetTick=Long.MIN_VALUE;}
    private CombatAccents(){}
}
