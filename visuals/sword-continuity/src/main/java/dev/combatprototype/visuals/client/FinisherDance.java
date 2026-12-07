package dev.combatprototype.visuals.client;

import dev.combatprototype.finisher.FinisherTimeline;
import dev.combatprototype.network.FinisherStatePayload;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import static dev.combatprototype.network.FinisherStatePayload.*;

@EventBusSubscriber(modid="combatprototype_visuals",value=Dist.CLIENT)
public final class FinisherDance {
    static final Map<ExpansionEffects.Finisher,Scene> scenes=new WeakHashMap<>();

    private static final double HALF_ARC=Math.toRadians(75);
    record Stroke(Vec3 middle,Vec3 tangentAtCenter,Vec3 bulge,double radius,double width,long born,boolean thrust,int index) {
        Vec3 radial(double u){
            double a=(2*u-1)*HALF_ARC;
            return bulge.scale(Math.cos(a)).add(tangentAtCenter.scale(Math.sin(a)));
        }
        Vec3 point(double u){return middle.add(radial(u).subtract(bulge).scale(radius));}
        Vec3 tangent(double u){
            double a=(2*u-1)*HALF_ARC;
            return tangentAtCenter.scale(Math.cos(a)).subtract(bulge.scale(Math.sin(a)));
        }
        double thickness(double u){return width*Math.pow(Math.max(0,Math.sin(Math.PI*u)),.68);}
        Vec3 normal(){return tangentAtCenter.cross(bulge);}
    }

    // Arc midpoints are anchored to different anatomical heights and flanks. Angles describe a real cutting plane.
    private record Cut(double side,double height,double depth,double bearing,double slope,double bank,double radius,double width,int direction){}
    private static final double FINAL_RADIUS=4.5/(2*Math.sin(HALF_ARC));
    private static final Cut[] PHASE={
        new Cut(-.60,.80,-.30,-15,-38,44,2.40,.82,1),new Cut(.73,.41,.25,24,39,-53,2.62,.78,-1),
        new Cut(-.28,.49,.44,-23,5,72,2.30,.68,1),new Cut(.45,.77,-.35,13,-51,-49,2.76,.92,-1)};
    private static final Cut[] STOP={
        new Cut(-.72,.84,-.32,-23,-18,66,2.22,.65,1),new Cut(.48,.73,.36,22,-41,-52,2.69,.82,-1),
        new Cut(-.80,.42,.28,-10,33,56,2.28,.67,-1),new Cut(.78,.53,-.46,31,5,-78,2.78,.87,1),
        new Cut(.62,.34,.37,-38,27,-68,2.24,.68,1),new Cut(-.53,.69,-.51,16,-26,61,2.55,.86,-1),
        new Cut(.33,.77,.77,-2,37,63,FINAL_RADIUS,.95,1),new Cut(-.38,.57,.57,4,-38,61,FINAL_RADIUS,.95,-1)};
    static final class Scene {
        final ClientLevel level;
        final boolean stop;
        final Vec3 across,forward;
        final Stroke[] strokes=new Stroke[8];
        long origin,flashAt=-100;
        boolean quiet,sheathed,flashed;
        Cue sound;
        Scene(ClientLevel level,FinisherStatePayload p){
            this.level=level;stop=p.timeStop();origin=ClientEffects.tick;
            Vec3 delta=p.path().getLast().subtract(p.path().getFirst()).multiply(1,0,1).normalize();
            Vec3 lateral=new Vec3(-delta.z,0,delta.x);
            across=lateral;forward=delta;
        }
        void silence(){if(sound!=null)sound.finish();sound=null;}
        void play(String name,Vec3 position,float gain,float pitch,int ticks){
            silence();
            if(!VisualConfig.SOUNDS.get())return;
            sound=new Cue(level,"sfx_finisher_"+name,position,gain,pitch,ticks);
            Minecraft.getInstance().getSoundManager().play(sound);
        }
        void strike(int index,boolean thrust,Entity target,boolean replay){
            Cut cut=(stop?STOP:PHASE)[index];
            double side=Math.clamp(target.getBbWidth()*.5,.3,1.4),h=Math.clamp(target.getBbHeight(),.9,4.2);
            Vec3 point=target.position().add(across.scale(cut.side*side)).add(0,cut.height*h,0).add(forward.scale(cut.depth*side));
            double yaw=Math.toRadians(cut.bearing),pitch=Math.toRadians(cut.slope),bank=Math.toRadians(cut.bank);
            Vec3 horizontal=across.scale(Math.cos(yaw)).add(forward.scale(Math.sin(yaw)));
            Vec3 tangent=horizontal.scale(Math.cos(pitch)).add(0,Math.sin(pitch),0);
            Vec3 rise=horizontal.scale(-Math.sin(pitch)).add(0,Math.cos(pitch),0);
            Vec3 depth=forward.scale(Math.cos(yaw)).subtract(across.scale(Math.sin(yaw)));
            Vec3 bulge=rise.scale(Math.cos(bank)).add(depth.scale(Math.sin(bank)));
            if((index&2)==0)bulge=bulge.scale(-1);
            long tick=ClientEffects.tick;
            int at=FinisherTimeline.strike(stop,index);
            if(!replay)origin=tick-at;
            strokes[index]=new Stroke(point,tangent.scale(cut.direction),bulge,cut.radius,cut.width,replay?origin+at:tick,thrust,index);
            if(!replay)play(thrust?"thrust":"slash",point,thrust?.72f:.86f,thrust?1.28f+index*.008f:1.11f-index*.019f,thrust?2:4);
        }
    }
    // Short positional cues with a one-tick release. A cancel cuts only this actor's sound.
    private static final class Cue extends AbstractTickableSoundInstance {
        final ClientLevel level;
        final int duration;
        int elapsed;
        Cue(ClientLevel level, String name, Vec3 at, float gain, float pitch, int ticks) {
            super(SoundEvent.createVariableRangeEvent(VisualAssets.id(name)), SoundSource.PLAYERS, RandomSource.create());
            this.level = level;
            duration = ticks;
            x = at.x; y = at.y; z = at.z;
            volume = VisualConfig.VOLUME.get().floatValue() * gain * (name.endsWith("_resolve") ? VisualConfig.RESOLUTION : VisualConfig.STRIKES).get().floatValue();
            this.pitch = pitch;
        }
        void finish() { stop(); }
        @Override public void tick() {
            if (++elapsed >= duration || Minecraft.getInstance().level != level || !VisualConfig.SOUNDS.get()) stop();
            else if (elapsed == duration - 1) volume *= .4f;
        }
    }


    public static void receive(FinisherStatePayload p){
        var mc=Minecraft.getInstance();
        if(mc.level==null||!mc.level.dimension().location().equals(p.dimension()))return;
        var sessions=ExpansionEffects.FINISHERS;
        var f=sessions.get(p.actorUuid());
        boolean replay=p.reason().startsWith("tracking");
        if(p.stage()==BEGIN){
            if(p.path().size()<2||p.sword().isEmpty())return;
            Scene previous=scenes.remove(f);if(previous!=null)previous.silence();
            f=new ExpansionEffects.Finisher(p);
            Scene scene=new Scene(mc.level,p);
            if(p.reason().startsWith("tracking/")){
                try{scene.origin-=Math.clamp(Long.parseLong(p.reason().substring(9)),0,p.duration());}
                catch(NumberFormatException ignored){}
            }
            sessions.put(p.actorUuid(),f);scenes.put(f,scene);ExpansionEffects.finishers++;
            if(!replay){
                var actor=mc.level.getPlayerByUUID(p.actorUuid());
                if(actor!=null)OriginAfterimage.leave(p.actorUuid(),p.path().getFirst(),actor.yBodyRot,14);
                scene.play("pass",p.path().getFirst(),.43f,1.21f,4);
            }
            return;
        }
        if(f==null||f.begin.token()!=p.token()||p.sequence()<=f.sequence)return;
        Scene scene=scenes.get(f);
        if(scene==null||scene.level!=mc.level)return;
        f.sequence=p.sequence();f.stage=p.stage();f.index=p.swordIndex();f.milestoneAt=ClientEffects.tick;
        if(p.stage()==CANCEL){
            scene.silence();scenes.remove(f);sessions.remove(p.actorUuid());return;
        }
        Entity target=ExpansionEffects.entity(p.targetId(),p.targetUuid());
        if(target!=null){f.last=target.position();f.yaw=target.getYRot();}
        Vec3 center=f.last.add(0,target==null?1:target.getBbHeight()*.56,0);
        switch(p.stage()){
            case SLASH,THRUST -> {
                if(p.swordIndex()<0||p.swordIndex()>=4||target==null)return;
                boolean thrust=p.stage()==THRUST;
                int index=scene.stop?2*p.swordIndex()+(thrust?0:1):p.swordIndex();
                scene.strike(index,thrust,target,replay);CombatAccents.bladeNodes++;
            }
            case DAMAGE -> {
                scene.silence();
                scene.flashAt=ClientEffects.tick;
                if(!replay){
                    ImpactFeel.pair(p.actorUuid(),p.targetUuid(),scene.stop?3:2);
                    CombatAccents.settlements++;
                    scene.play(scene.stop?"shatter":"resolve",center,scene.stop?1.0f:.72f,1f,scene.stop?19:5);
                }
            }
            case END -> {f.ended=ClientEffects.tick;if(scene.flashAt<0)scene.silence();}
            default -> {}
        }
    }

    @SubscribeEvent public static void ticks(ClientTickEvent.Post event){
        var mc=Minecraft.getInstance();if(mc.level==null)return;
        for(var entry:scenes.entrySet()){
            var f=entry.getKey();var scene=entry.getValue();
            if(scene.level!=mc.level||f.stage==END||f.stage==CANCEL||scene.flashAt>=0)continue;
            long age=ClientEffects.tick-scene.origin;
            if(FinisherTimeline.quiet(scene.stop,age)&&!scene.quiet){
                scene.quiet=true;scene.play("vacuum",f.last,.25f,1f,9);
            }
            if(age>=FinisherTimeline.sheath(scene.stop)&&!scene.sheathed){
                scene.sheathed=true;
                scene.play("sheath",f.begin.path().getLast().add(0,1,0),scene.stop?.88f:.56f,scene.stop?1f:1.17f,scene.stop?2:3);
            }
        }
    }
    private FinisherDance(){}
}
