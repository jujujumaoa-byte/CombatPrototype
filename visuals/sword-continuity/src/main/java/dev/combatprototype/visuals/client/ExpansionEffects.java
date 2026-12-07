package dev.combatprototype.visuals.client;

import dev.combatprototype.client.ClientFinisherTimelineEvent;
import dev.combatprototype.network.FinisherStatePayload;
import dev.combatprototype.visuals.FxPayload;
import dev.combatprototype.visuals.VisualsMod;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/** Presentation-only consumers of confirmed core milestones. Never moves entities or applies damage. */
@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
public final class ExpansionEffects {
    public static final class Extra {
        long token,microToken,at,phaseAt,phaseEnded=-1,parryToken,lockToken,lockClosed=-1;
        boolean phase,grab;int targetId=-1;UUID targetUuid;
        String shot;long shotAt;long powerLand=-1;
        int punchIndex,punchLead=6;long punchAt,punchHitAt=-1;
    }
    public record MarkerKey(UUID owner,UUID target){}
    public static final class Marker {
        final UUID owner,target;final int id;final long token,began;long ended=-1;
        Vec3 last;
        Marker(FxPayload p){owner=p.uuid();target=p.targetUuid();id=p.targetId();token=p.token();began=ClientEffects.tick;last=new Vec3(p.x(),p.y(),p.z());}
    }
    public static final class Finisher {
        final FinisherStatePayload begin;final ItemStack sword;long milestoneAt,ended=-1;int sequence;byte stage;int index;
        Vec3 last;float yaw;
        Finisher(FinisherStatePayload p){begin=p;sword=p.sword();sequence=p.sequence();stage=p.stage();milestoneAt=ClientEffects.tick;last=p.path().getLast();}
        public double trackTime(float partial){
            return VisualTiming.finisher(stage,index,begin.duration(),(ClientEffects.tick+partial-milestoneAt)/20);
        }
    }
    private record Delayed(long at,Runnable action){}
    public static final Map<UUID,Extra> EXTRAS=new HashMap<>();
    public static final Map<MarkerKey,Marker> MARKERS=new LinkedHashMap<>();
    public static final Map<UUID,Finisher> FINISHERS=new LinkedHashMap<>();
    private static final Map<UUID,Long> ARROWS=new HashMap<>();
    private static final List<Delayed> DELAYED=new ArrayList<>();
    public static long blackFlashes,grabs,rankBursts,microDodges,locks,finishers,phaseStarts,powerDodges,arrowTrails;
    public static long grabWindups,grabImpacts,grabLastDuration;
    private static Extra extra(UUID id){return EXTRAS.computeIfAbsent(id,k->new Extra());}
    public static Entity entity(int id,UUID uuid){var level=Minecraft.getInstance().level;Entity e=level==null?null:level.getEntity(id);return e!=null&&e.getUUID().equals(uuid)&&e.isAlive()?e:null;}
    private static Vec3 chest(Entity e){return e.position().add(0,e.getBbHeight()*.55,0);}
    private static void shot(Extra e,String name){e.shot=name;e.shotAt=ClientEffects.tick;}
    private static void later(int ticks,Runnable action){if(DELAYED.size()<256)DELAYED.add(new Delayed(ClientEffects.tick+ticks,action));}
    public static void blackFlash(Vec3 at,float yaw){
        blackFlashes++;FxParticles.burst("fx_black_flash_crack",at,yaw,1.1f,1);FxParticles.burst("fx_black_flash_burst",at,yaw,1.4f,1);
        FxParticles.burst("fx_black_flash_arcs_v002",at,yaw,2.4f,1);FxParticles.burst("fx_black_flash_core_v002",at,yaw,.85f,1);
        later(1,()->FxParticles.burst("fx_black_flash_sparks_v002",at,yaw,2.6f,1));
        FxSounds.play("sfx_black_flash_impact",at,1);later(2,()->FxSounds.play("sfx_black_flash_tail",at,.45f));
    }
    public static void receive(FxPayload p){
        Extra e=extra(p.uuid());Vec3 at=new Vec3(p.x(),p.y(),p.z());
        switch(p.action()){
            case FxPayload.PHASE_JAB -> {
                if(p.a()==0) { Foley.play("slip_pass",at,.38f,1.13f);OriginAfterimage.leave(p.uuid(),at,p.yaw(),9); shot(e,"phase_dash_jab"); }
                else if(p.a()==1) { shot(e,"phase_dash_hit"); }
                else if("phase_dash_jab".equals(e.shot)){ shot(e,"phase_dash_brake"); }
            }
            case FxPayload.GRAB->{
                if(p.token()<e.token)break;
                if(p.a()==0){e.token=p.token();e.grab=true;e.punchIndex=0;e.punchHitAt=-1;e.targetId=p.targetId();e.targetUuid=p.targetUuid();ContactRecoil.hold(entity(e.targetId,e.targetUuid),true);e.at=ClientEffects.tick;shot(e,"grab_start");grabs++;ClientEffects.stopForGrab(p.uuid());FxSounds.play("sfx_grab_success",at,.8f);FxParticles.burst("fx_grab_clamp",at.add(0,1,0),p.yaw(),.85f,1);}
                else if(p.token()==e.token){
                    if(p.a()==4&&e.grab&&p.b()>=1&&p.b()<=3&&p.b()>e.punchIndex){e.punchIndex=p.b();e.punchLead=Math.clamp(p.c(),1,40);e.punchAt=ClientEffects.tick;e.punchHitAt=-1;grabWindups++;FxSounds.play("sfx_combo_swing_"+p.b(),at,p.b()==3?.72f:.25f);}
                    else if(p.a()==1&&e.grab&&p.b()>=1&&p.b()<=3){e.punchIndex=p.b();e.punchHitAt=ClientEffects.tick;grabImpacts++;if(p.b()==3)ContactRecoil.hold(entity(e.targetId,e.targetUuid),false);if(p.c()>0){Entity target=entity(e.targetId,e.targetUuid),attacker=actor(p.uuid());
                        if(p.b()<3 && target instanceof net.minecraft.world.entity.LivingEntity victim && attacker instanceof net.minecraft.world.entity.LivingEntity caster) ContactRecoil.grab(victim,caster,p.b());
                        Vec3 impact=target==null?at.add(0,1,0):chest(target);if(target!=null&&attacker!=null){Vec3 dir=attacker.getEyePosition().subtract(impact).normalize();impact=impact.add(dir.scale(VisualTiming.surfaceDistance(target.getBbWidth(),target.getBbHeight(),dir.x,dir.y,dir.z)));}FxParticles.burst("fx_combo_impact_0"+p.b(),impact,p.yaw(),p.b()==3?1.25f:p.b()==2?1:.8f,1);FxSounds.play("sfx_combo_hit_"+p.b(),impact,p.b()==3?1.17f:.84f);
                        ImpactFeel.pair(p.uuid(),p.targetUuid(),p.b()==3?3:1);
                        if(p.b()==3)CombatScreenFx.contact(impact,"heavy");
                        if(p.b()==3)ImpactFeel.pulse(p.uuid(),p.targetUuid(),impact,Vec3.directionFromRotation(0,p.yaw()),.145,4.4);}}
                    else if(p.a()==2){ContactRecoil.hold(entity(e.targetId,e.targetUuid),false);e.grab=false;grabLastDuration=ClientEffects.tick-e.at;shot(e,"grab_end");}
                    else if(p.a()==3){ContactRecoil.hold(entity(e.targetId,e.targetUuid),false);e.grab=false;e.punchIndex=0;e.shot=null;}
                }
            }
            case FxPayload.BREAK_RANKS->{rankBursts++;FxParticles.burst("fx_break_ranks_ring",at.add(0,.035,0),p.yaw(),6,1);FxParticles.burst("fx_break_ranks_wind",at.add(0,.7,0),p.yaw(),6,1);FxParticles.debris("fx_break_ranks_grit",at.add(0,.1,0),12);}
            case FxPayload.MICRO->{if(p.token()<=e.microToken)break;e.microToken=p.token();String[] names={"f","fr","r","br","b","bl","l","fl"};shot(e,"micro_dodge_"+names[Math.floorMod(p.a(),8)]);microDodges++;FxParticles.burst("fx_micro_dodge_dust",at.add(0,.035,0),p.yaw(),1,1);FxParticles.burst("fx_micro_dodge_streak",at.add(0,1,0),p.yaw(),1.5f,1);FxSounds.play("sfx_micro_dodge",at,.8f);}
            case FxPayload.REWARD->{FxParticles.burst("fx_black_flash_reward",at.add(0,1,0),p.yaw(),.8f,1);later(3,()->FxSounds.play("sfx_black_flash_reward",at,.5f));}
            case FxPayload.LOCK->{
                if(p.token()<e.lockToken||p.token()<=e.lockClosed)break;
                e.lockToken=p.token();
                if(p.a()==0&&p.targetId()>=0){
                    MarkerKey key=new MarkerKey(p.uuid(),p.targetUuid());Marker old=MARKERS.get(key);
                    if(old==null||old.token!=p.token()){MARKERS.put(key,new Marker(p));locks++;FxSounds.play("sfx_crossbow_lock_each",at,.7f,new float[]{.92f,1,1.10f,1.22f}[Math.floorMod(p.b(),4)]);}
                }else{
                    e.lockClosed=p.token();endMarkers(p.uuid(),p.token());
                    if(p.a()==1){shot(e,"crossbow_release");FxSounds.play("sfx_crossbow_lock_release",at,.9f);}
                }
            }
            case FxPayload.ARROW->{if(p.a()==1){ARROWS.put(p.uuid(),ClientEffects.tick);FxParticles.burst("fx_homing_trail",at,p.yaw(),.32f,1);arrowTrails++;FxSounds.loop(p.uuid(),"arrow","sfx_homing_arrow_travel",.35f);}else{ARROWS.remove(p.uuid());FxSounds.stop(p.uuid(),"arrow");}}
            default->{}
        }
    }
    public static void crossbowCancelled(UUID actor,long token){endMarkers(actor,token);}
    private static void endMarkers(UUID owner,long token){for(Marker m:MARKERS.values())if(m.owner.equals(owner)&&m.token<=token&&m.ended<0)m.ended=ClientEffects.tick;}
    public static void parry(FxPayload p,ClientEffects.State state){
        Extra e=extra(p.uuid());boolean phase=p.a()==2&&p.b()==2;
        if(phase&&(!e.phase||e.parryToken!=p.token())){
            e.phase=true;e.phaseAt=ClientEffects.tick;e.phaseEnded=-1;phaseStarts++;
            FxSounds.play("sfx_phase_sharingan_activate",new Vec3(p.x(),p.y()+1,p.z()),.8f);FxSounds.play("sfx_phase_kamui_warp",new Vec3(p.x(),p.y(),p.z()),.7f);
            FxSounds.loop(p.uuid(),"phase","sfx_phase_loop",.25f);
        }else if(!phase&&e.phase)endPhase(p.uuid(),e);
        if(p.a()==2&&p.b()==3&&e.parryToken!=p.token()){
            shot(e,"power_dodge_back");powerDodges++;e.powerLand=ClientEffects.tick+Math.max(1,p.c());
            Vec3 at=new Vec3(p.x(),p.y(),p.z());FxParticles.burst("fx_power_dodge_afterimage",at.add(0,1,0),p.yaw(),1.5f,1);FxParticles.burst("fx_power_dodge_air_cut",at.add(0,1,0),p.yaw(),1.4f,1);FxSounds.play("sfx_power_dodge_launch",at,.9f);
        }
        // Windup and successful state share a token; remember only resolved outcomes.
        if(p.a()==2)e.parryToken=p.token();
    }
    private static void endPhase(UUID id,Extra e){e.phase=false;e.phaseEnded=ClientEffects.tick;shot(e,"phase_end");FxSounds.stop(id,"phase");Entity actor=actor(id);if(actor!=null){FxSounds.play("sfx_phase_end",actor.position(),.7f);}}
    public static Entity actor(UUID uuid){var state=ClientEffects.STATES.get(uuid);return state==null?null:entity(state.entityId,uuid);}
    public static ClientEffects.Pose pose(UUID id,float partial){
        Finisher f=FINISHERS.get(id);
        if(f!=null){
            var scene=FinisherDance.scenes.get(f);
            if(scene!=null && f.ended<0){
                double age=ClientEffects.tick+partial-scene.origin;
                int arrival=dev.combatprototype.finisher.FinisherTimeline.arrival(scene.stop);
                int sheath=dev.combatprototype.finisher.FinisherTimeline.sheath(scene.stop);
                if(age<arrival)return ClientEffects.pose("finisher_pass",Math.max(0,age/arrival*.27));
                if(age<sheath)return scene.stop ? ClientEffects.pose("finisher_back_guard",0)
                        : ClientEffects.pose("finisher_summon",.18);
                return ClientEffects.pose(scene.stop?"finisher_back_sheath":"finisher_finish",Math.clamp((age-sheath)/20,0,.29));
            }
        }
        Extra e=EXTRAS.get(id);if(e==null)return null;
        var punch=grabPunchPose(e,partial);if(punch!=null)return punch;
        if(e.shot!=null){var clip=VisualAssets.clips.get("anim_player_"+e.shot);double seconds=(ClientEffects.tick+partial-e.shotAt)/20;if(clip!=null&&seconds<=clip.duration)return ClientEffects.pose(e.shot,seconds);}
        if(e.grab)return loopPose("grab_hold",(ClientEffects.tick+partial-e.at)/20);
        if(e.phase){double seconds=(ClientEffects.tick+partial-e.phaseAt)/20;var begin=VisualAssets.clips.get("anim_player_phase_begin");double length=begin==null?.45:begin.duration;return seconds<length?ClientEffects.pose("phase_begin",seconds):loopPose("phase_loop",seconds-length);}
        return null;
    }
    private static ClientEffects.Pose grabPunchPose(Extra e,float partial){
        if(e.punchIndex<1||e.punchIndex>3)return null;
        String name="grab_punch_0"+e.punchIndex;var clip=VisualAssets.clips.get("anim_player_"+name);if(clip==null)return null;
        double seconds;
        if(e.punchHitAt<0){if(!e.grab)return null;seconds=VisualTiming.grabWindup(e.punchIndex,clip.duration,ClientEffects.tick+partial-e.punchAt,Math.max(1,e.punchLead));}
        else{double after=ClientEffects.tick+partial-e.punchHitAt;if(after>6)return null;seconds=VisualTiming.grabRecovery(e.punchIndex,clip.duration,after);}
        return ClientEffects.pose(name,seconds);
    }
    public static boolean grabArms(UUID id){
        Extra e=EXTRAS.get(id);return e!=null&&(e.grab||e.punchHitAt>=0&&ClientEffects.tick-e.punchHitAt<=6||"grab_end".equals(e.shot)&&ClientEffects.tick-e.shotAt<=10);
    }
    /** Legacy per-bone access uses the same full-body clock as the PAL layer. */
    public static ClientEffects.Pose armPose(UUID id,String bone,float partial,ClientEffects.Pose fallback){
        return fallback;
    }
    private static ClientEffects.Pose loopPose(String name,double seconds){var clip=VisualAssets.clips.get("anim_player_"+name);return clip==null?null:ClientEffects.pose(name,Math.max(0,seconds)%clip.duration);}
    @SubscribeEvent public static void finisher(ClientFinisherTimelineEvent event){
        FinisherStatePayload p=event.data();var mc=Minecraft.getInstance();if(mc.level==null||!mc.level.dimension().location().equals(p.dimension()))return;
        try{
            Finisher f=FINISHERS.get(p.actorUuid());
            if(p.stage()==FinisherStatePayload.BEGIN){
                if(p.path().isEmpty()||p.sword().isEmpty())return;
                f=new Finisher(p);FINISHERS.put(p.actorUuid(),f);finishers++;FxSounds.play("sfx_finisher_pass",p.path().getFirst(),.8f);return;
            }
            if(f==null||p.token()!=f.begin.token()||p.sequence()<=f.sequence)return;
            f.sequence=p.sequence();f.stage=p.stage();f.index=p.swordIndex();f.milestoneAt=ClientEffects.tick;
            Entity target=entity(p.targetId(),p.targetUuid());if(target!=null){f.last=target.position();f.yaw=target.getYRot();}
            Vec3 at=f.last.add(0,1.2,0);
            switch(p.stage()){
                case FinisherStatePayload.SWORDS_APPEAR->{FxParticles.burst("fx_finisher_summon_flare",at,0,2.5f,1);FxSounds.play("sfx_finisher_summon",at,.8f);}
                case FinisherStatePayload.THRUST,FinisherStatePayload.SLASH->{boolean thrust=p.stage()==FinisherStatePayload.THRUST;FxParticles.burst(thrust?"fx_finisher_thrust_trail":"fx_finisher_slash_trail",at,f.yaw,1.5f,1);FxParticles.burst("fx_finisher_blade_mark",at,f.yaw,1,1);FxSounds.play(thrust?"sfx_finisher_thrust":"sfx_finisher_slash",at,.7f);}
                case FinisherStatePayload.DAMAGE->{if(p.healthLoss()>0){FxParticles.burst("fx_finisher_resolve",at,f.yaw,2.5f,1);FxSounds.play("sfx_finisher_resolve",at,1);}}
                case FinisherStatePayload.END->{f.ended=ClientEffects.tick;FxSounds.play("sfx_finisher_converge",at,.6f);}
                case FinisherStatePayload.CANCEL->{FINISHERS.remove(p.actorUuid());}
                default->{}
            }
        }catch(RuntimeException error){VisualsMod.LOG.warn("Finisher presentation skipped; core state preserved",error);FINISHERS.remove(p.actorUuid());}
    }
    public static void thaw(UUID id,long held){Extra e=EXTRAS.get(id);if(e!=null){e.shotAt+=held;e.phaseAt+=held;e.at+=held;}}
    public static void tick(){
        var mc=Minecraft.getInstance();if(mc.level==null)return;
        var due=new ArrayList<Delayed>();for(var d:DELAYED)if(d.at<=ClientEffects.tick)due.add(d);DELAYED.removeAll(due);for(var d:due)d.action.run();
        for(var entry:EXTRAS.entrySet()){
            UUID id=entry.getKey();Extra e=entry.getValue();Entity a=actor(id);
            if(a==null){e.grab=false;e.shot=null;if(e.phase)endPhase(id,e);endMarkers(id,Long.MAX_VALUE);continue;}
            if(e.powerLand>=0&&ClientEffects.tick>=e.powerLand){e.powerLand=-1;FxParticles.burst("fx_power_dodge_landing",a.position().add(0,.03,0),a.getYRot(),1.5f,1);FxSounds.play("sfx_power_dodge_land",a.position(),.7f);}
            if(e.grab&&ClientEffects.tick%5==0)FxParticles.burst("fx_grab_foot_dust",a.position().add(0,.03,0),a.getYRot(),.6f,1);
            var state=ClientEffects.STATES.get(id);if(state!=null&&state.kind==3&&ClientEffects.tick%10==0)FxParticles.burst("fx_crossbow_charge",chest(a),a.getYRot(),.9f,1);
        }
        for(var stop:ClientEffects.STOPS.values())if(stop.active()&&stop.remaining>4&&(ClientEffects.tick-stop.began)%15==0){Entity a=actor(stop.actor);if(a!=null)FxParticles.stopWave(stop.actor,a.position().add(0,.03,0));}
        for(Marker m:MARKERS.values()){
            Entity target=entity(m.id,m.target);if(target!=null)m.last=chest(target);
            if(m.ended<0&&(target==null||actor(m.owner)==null))m.ended=ClientEffects.tick;
        }
        MARKERS.values().removeIf(m->m.ended>=0&&ClientEffects.tick-m.ended>6);
        FINISHERS.values().removeIf(f->{
            Entity target=entity(f.begin.targetId(),f.begin.targetUuid());if(target!=null){f.last=target.position();f.yaw=target.getYRot();}
            return entity(f.begin.actorId(),f.begin.actorUuid())==null||ClientEffects.tick-f.milestoneAt>240||f.ended>=0&&ClientEffects.tick-f.ended>6;
        });
        ARROWS.entrySet().removeIf(e->{if(actor(e.getKey())==null||ClientEffects.tick-e.getValue()>5){FxSounds.stop(e.getKey(),"arrow");return true;}return false;});
        EXTRAS.entrySet().removeIf(e->actor(e.getKey())==null&&!ClientEffects.STATES.containsKey(e.getKey()));
        if(MARKERS.size()>128)MARKERS.clear();if(FINISHERS.size()>32)FINISHERS.clear();
    }
    public static void removeActor(UUID id){EXTRAS.remove(id);FINISHERS.remove(id);ARROWS.remove(id);MARKERS.entrySet().removeIf(e->e.getKey().owner().equals(id));FxSounds.stop(id,"phase");FxSounds.stop(id,"arrow");}
    public static void clear(){for(UUID id:EXTRAS.keySet())FxSounds.stop(id,"phase");for(UUID id:ARROWS.keySet())FxSounds.stop(id,"arrow");EXTRAS.clear();MARKERS.clear();FINISHERS.clear();ARROWS.clear();DELAYED.clear();}
    private ExpansionEffects(){}
}
