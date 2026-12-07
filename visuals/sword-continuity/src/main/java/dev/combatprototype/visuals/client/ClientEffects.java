package dev.combatprototype.visuals.client;

import dev.combatprototype.network.ParryStatePayload;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.visuals.FxPayload;
import dev.combatprototype.visuals.VisualsMod;
import dev.combatprototype.visuals.VisualServer;
import java.util.HashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
public final class ClientEffects {
    public record Pose(String animation,String set,String segment,double seconds){}
    public static final class State {
        public final UUID uuid;public int entityId;
        long lastSequence,received,chargeToken,parryToken,slashToken,readyAt,cancelAt=-1,shotAt,deflectedAt=-1000;
        long punchReleaseToken;
        long stepToken=Long.MIN_VALUE;
        int kind,confirmed,required,parryState,outcome,remaining,stun;
        String shot;boolean frozen,held;
        Pose frozenPose,lastPose;long frozenAt;
        final SwordChargePose sword = new SwordChargePose();
        ItemStack swordItem;
        int swordSlot = -1;
        State(FxPayload p){uuid=p.uuid();entityId=p.entityId();}
    }
    public static final class Stop {
        public final UUID actor;public final Vec3 center;public final float radius;public final long began;
        public long ended=-1;public int remaining;boolean haltPlayed,countdownPlayed;
        Stop(FxPayload p){actor=p.uuid();center=new Vec3(p.x(),p.y(),p.z());radius=p.scale();began=tick;remaining=p.c();}
        public double age(float partial){return (tick+partial-(ended<0?began:ended))/20;}
        public boolean active(){return ended<0;}
    }
    public static final Map<UUID,State> STATES=new HashMap<>();
    public static final Map<UUID,Stop> STOPS=new HashMap<>();
    private static ClientLevel level;
    public static long tick,packets;
    public static final long[] observed=new long[FxPayload.MAX_ACTION+1];
    public static Pose pose(String name,double seconds){
        var clip=VisualAssets.clips.get("anim_player_"+name);if(clip==null)return null;
        String set=clip.set!=null?clip.set:name.startsWith("punch_")?"S01":name.startsWith("sword_")?"S02":"S03";
        return new Pose("anim_player_"+name,set,clip.segment!=null?clip.segment:clipSegment(name),Math.max(0,Math.min(clip.duration,seconds)));
    }
    private static String clipSegment(String name){return name.startsWith("punch_")?name.substring(6):name.startsWith("sword_")?name.substring(6):name;}
    private static SwordChargePose.Key swordKey(State state, double now) {
        if (state.kind != ChargeKind.SWORD.ordinal()) return null;
        if (state.readyAt >= 0 && state.required > 0 && state.confirmed >= state.required) {
            double seconds = Math.max(0, (now - state.readyAt) / 20);
            double ready = swordDuration(state.sword, SwordChargePose.Phase.CHARGE_READY);
            if (seconds <= ready) return new SwordChargePose.Key(SwordChargePose.Phase.CHARGE_READY, seconds / ready);
            double hold = swordDuration(state.sword, SwordChargePose.Phase.CHARGE_HOLD);
            return new SwordChargePose.Key(SwordChargePose.Phase.CHARGE_HOLD, ((seconds - ready) % hold) / hold);
        }
        double progress = Math.clamp(state.confirmed + Math.clamp(now - state.received, 0, 4),
                0, Math.max(0, state.required - 1));
        double start = swordDuration(state.sword, SwordChargePose.Phase.CHARGE_START) * 20;
        if (progress < start) return new SwordChargePose.Key(SwordChargePose.Phase.CHARGE_START, progress / start);
        return new SwordChargePose.Key(SwordChargePose.Phase.CHARGE_LOOP,
                Math.clamp((progress - start) / Math.max(1, state.required - start), 0, 1));
    }

    private static double swordDuration(SwordChargePose sword, SwordChargePose.Phase phase) {
        return swordDuration(sword.branch(), phase);
    }

    private static double swordDuration(SwordChargePose.Branch branch, SwordChargePose.Phase phase) {
        RigClip clip = VisualAssets.clips.get("anim_player_" + branch.clip(phase));
        return clip == null || clip.duration <= 0 ? phase.baselineSeconds : clip.duration;
    }

    private static double swordClock(State state, float partial) {
        return state.frozen ? state.frozenAt : tick + partial;
    }

    private static SwordChargePose.Sample swordSample(State state, float partial) {
        double now = swordClock(state, partial);
        return state.sword.sample(now, swordKey(state, now));
    }

    static SwordChargePose.Sample swordPose(UUID id, float partial) {
        State state = STATES.get(id);
        if (state == null || DimensionCutVisualListener.pose(id, partial) != null
                || ExpansionEffects.pose(id, partial) != null) return null;
        return swordSample(state, partial);
    }

    private static void rememberSword(State state, Entity actor) {
        Player player = actor instanceof Player p ? p : null;
        ItemStack item = player == null ? ItemStack.EMPTY : player.getMainHandItem();
        state.swordItem = item.isEmpty() ? null : item.copy();
        state.swordSlot = player != null && player == Minecraft.getInstance().player ? player.getInventory().selected : -1;
    }

    private static boolean holdingSameSword(State state, Player player) {
        ItemStack hand = player.getMainHandItem();
        if (state.swordSlot >= 0 && player.getInventory().selected != state.swordSlot) return false;
        return !hand.isEmpty() && (state.swordItem == null ? !CombatConfig.SPEC.isLoaded()
                || WeaponClassifier.classify(hand) == ChargeKind.SWORD : ItemStack.isSameItem(state.swordItem, hand));
    }

    static boolean isOriginalSword(Player player) {
        State state = STATES.get(player.getUUID());
        return state != null && holdingSameSword(state, player);
    }

    private static void cancelSword(State state) {
        double now = swordClock(state, 0);
        state.sword.cancel(now, swordKey(state, now));
        if (state.kind == ChargeKind.SWORD.ordinal()) {
            state.kind = 0;
            FxSounds.stop(state.uuid);
        }
    }

    public static Pose pose(UUID id,float partial){
        Pose dimensionCut=DimensionCutVisualListener.pose(id,partial);if(dimensionCut!=null)return dimensionCut;
        var world=Minecraft.getInstance().level;
        var actor=world==null?null:world.getPlayerByUUID(id);
        var motion=actor==null?null:dev.combatprototype.client.TrialPoseView.motion(actor,partial);
        if(motion!=null){
            var trial=pose(motion.clip(),motion.seconds());
            if(trial!=null)return trial;
        }
        State s=STATES.get(id);if(s==null)return null;
        if(s.frozen && swordSample(s, partial) == null)return s.frozenPose;
        double deflect=tick+partial-s.deflectedAt;
        if(deflect>=0 && deflect<5)return pose("parry_success",deflect/20);
        Pose extra=ExpansionEffects.pose(id,partial);if(extra!=null)return extra;
        var sword = swordSample(s, partial);
        if (sword != null && sword.key() != null) {
            var key = sword.key();
            return pose(sword.branch().clip(key.phase()), key.fraction() * swordDuration(sword.branch(), key.phase()));
        }
        if(s.kind==3)return pose("crossbow_charge",(tick+partial-s.received)/20%1);
        if(s.kind==1){
            double start=.3;
            if(s.required>0&&s.confirmed>=s.required) return pose("punch_charge_ready",(tick+partial-s.readyAt)/20);
            double progress=Math.min(Math.max(0,s.required-1),s.confirmed+Math.min(4,tick+partial-s.received));
            if(progress<start*20)return pose("punch_charge_start",progress/20);
            var clip=VisualAssets.clips.get("anim_player_punch_charge_loop");
            return pose("punch_charge_loop",clip==null?0:(progress-start*20)/Math.max(1,s.required-start*20)*clip.duration);
        }
        if(s.parryState==1)return pose("parry_prepare",(tick+partial-s.shotAt)/20);
        if(s.shot==null)return null;
        double elapsed=(tick+partial-s.shotAt)/20;
        RigClip clip=VisualAssets.clips.get("anim_player_"+s.shot);if(clip==null)return null;
        if(elapsed<=clip.duration)return pose(s.shot,elapsed);
        if(s.shot.equals("punch_release")){
            RigClip next=VisualAssets.clips.get("anim_player_punch_recover");
            if(next!=null&&elapsed<=clip.duration+next.duration)return pose("punch_recover",elapsed-clip.duration);
        }
        return null;
    }
    private static void shot(State s,String name){s.shot=name;s.shotAt=tick;s.cancelAt=-1;}
    /** Grab success restores this source's normal screen immediately; other owners' stops remain. */
    public static void stopForGrab(UUID actor){clearTimeStop(actor);}
    static void clearTimeStop(UUID actor){if(STOPS.remove(actor)!=null)FxSounds.stop(actor);}
    public static void receive(FxPayload p){
        var mc=Minecraft.getInstance();if(mc.level==null||!p.valid()||!mc.level.dimension().location().equals(p.dimension()))return;
        if(level!=mc.level){clear();level=mc.level;}
        Entity e=mc.level.getEntity(p.entityId());if(e!=null&&!e.getUUID().equals(p.uuid()))return;
        State s=STATES.get(p.uuid());if(s==null||s.entityId!=p.entityId()){FxSounds.stop(p.uuid());if(s!=null)ExpansionEffects.removeActor(p.uuid());s=new State(p);STATES.put(p.uuid(),s);}if(p.sequence()<=s.lastSequence)return;
        s.lastSequence=p.sequence();s.entityId=p.entityId();packets++;observed[p.action()]++;
        Vec3 at=new Vec3(p.x(),p.y(),p.z());
        switch(p.action()){
            case FxPayload.CONTACT->ImpactFeel.receive(p,e,at);
            case FxPayload.CHARGE->{
                if (p.token() < s.chargeToken) break;
                double now = swordClock(s, 0);
                if (p.a() == ChargeKind.NONE.ordinal() && p.b() == VisualServer.SWORD_WINDUP_START) {
                    s.sword.awaitConfirmation(p.token(), now);
                } else if (p.a() == ChargeKind.NONE.ordinal() && p.b() == VisualServer.SWORD_WINDUP_END) {
                    s.sword.endWindup(p.token(), now);
                } else if (p.a() == ChargeKind.SWORD.ordinal()) {
                    boolean fresh = s.sword.accepts(p.token());
                    if (!fresh && !s.sword.charging()) break;
                    if (fresh) {
                        var previous = swordSample(s, 0);
                        boolean left = e instanceof Player player && player.getMainArm() == HumanoidArm.LEFT;
                        s.sword.begin(p.token(), left, now, previous);
                        rememberSword(s, e);
                        s.readyAt = -1;
                        s.shot = null;
                        s.cancelAt = -1;
                        FxSounds.loop(s.uuid, "sfx_sword_charge_loop");
                        FxSounds.play("sfx_sword_charge_start", at, .8F);
                    }
                    s.kind = p.a();
                    s.chargeToken = p.token();
                    s.required = p.c();
                    s.confirmed = p.b();
                    s.received = tick;
                    if (s.required > 0 && s.confirmed >= s.required && s.readyAt < 0) {
                        s.readyAt = tick;
                        FxSounds.play("sfx_sword_charge_ready", at, .8F);
                        FxParticles.burst("fx_sword_ready_gust", at.add(0, 1, 0), p.yaw(), 1, 1);
                    } else if (s.confirmed < s.required) {
                        s.readyAt = -1;
                    }
                } else if (p.a() == ChargeKind.CROSSBOW.ordinal()) {
                    s.sword.clear();
                    DuelCrossbow.charge(p,s.kind!=3 || s.chargeToken!=p.token());
                    s.kind=3;s.chargeToken=p.token();s.received=tick;s.confirmed=p.b();s.required=p.c();
                } else if (p.a() == ChargeKind.PUNCH.ordinal()) {
                    s.sword.clear();
                    boolean fresh=s.kind!=p.a()||s.chargeToken!=p.token();s.kind=p.a();s.chargeToken=p.token();s.required=p.c();s.confirmed=p.b();s.received=tick;
                    if(fresh){s.readyAt=-1;s.shot=null;s.cancelAt=-1;FxSounds.loop(s.uuid,"sfx_charge_air_loop");}
                    if(s.confirmed>=s.required&&s.required>0&&s.readyAt<0){s.readyAt=tick;FxSounds.play("sfx_charge_ready",at,.8f);FxParticles.burst("fx_punch_ready_pop",at.add(0,1,0),p.yaw(),1,1);}
                } else if (s.kind == ChargeKind.SWORD.ordinal() && p.token() == s.sword.token()) {
                    boolean release = s.required > 0 && (s.confirmed + 4 >= s.required || p.c() > 0 && p.b() >= p.c());
                    s.sword.stopCharging(now, swordKey(s, now), release);
                    s.kind = 0;
                    FxSounds.stop(s.uuid);
                } else if (s.kind == ChargeKind.PUNCH.ordinal()) {
                    s.lastPose=pose(s.uuid,0);s.cancelAt=tick+1;s.shot="punch_charge_cancel";s.kind=0;FxSounds.stop(s.uuid);
                } else if (s.kind == ChargeKind.CROSSBOW.ordinal()) {
                    s.kind=0;DuelCrossbow.inactive(s.uuid,p.token());
                }
            }
            case FxPayload.PUNCH_RELEASE->{if(p.token()>0&&p.token()<s.chargeToken)break;s.sword.clear();s.kind=0;s.punchReleaseToken=p.token();shot(s,"punch_release");CsprMelee.clearOldPunch(s.uuid,p.token());FxSounds.stop(s.uuid);FxSounds.play("sfx_punch_release",at,.9f);FxParticles.releasePunch(at,p.yaw());}
            case FxPayload.SLASH -> {
                if (p.token() < s.chargeToken || p.token() == s.slashToken) break;
                s.slashToken = p.token();
                var branch = s.sword.branch();
                boolean left = e instanceof Player player && player.getMainArm() == HumanoidArm.LEFT;
                double now = swordClock(s, 0);
                if (s.sword.confirmSlash(p.token(), now, left, swordKey(s, now),
                        swordDuration(branch, SwordChargePose.Phase.SLASH) * 20,
                        swordDuration(branch, SwordChargePose.Phase.RECOVER) * 20)) {
                    if (s.swordItem == null || p.token() != s.chargeToken) rememberSword(s, e);
                    s.chargeToken = p.token();
                    s.kind = 0;
                    s.shot = null;
                    s.cancelAt = -1;
                    FxSounds.stop(s.uuid);
                }
                FxSounds.play("sfx_sword_great_slash", at, 1);
                FxParticles.releaseSword(at, p.yaw(), p.scale(), p.b());
            }
            case FxPayload.FOLLOWUP_SPENT -> {
                ContactMarks.unarm(s.uuid);
                Foley.play("slip_pass",at,.34f,1.32f);
            }
            case FxPayload.REWARD -> {
                if(p.b()>0)ContactMarks.arm(s.uuid,e,p.b());
                ExpansionEffects.receive(p);
            }
            case FxPayload.HIT->{
                if(e instanceof net.minecraft.world.entity.LivingEntity body && VisualConfig.ANIMATIONS.get()) ContactRecoil.hit(body,at);
                if(p.a()>=4 && p.a()<=6 && p.c()==1)Foley.play("parry",at,.22f,.84f);
                if(p.a()==6){FxSounds.play("sfx_combo_hit_1",at,.46f);break;}
                if(p.a()==3){FxParticles.burst("fx_homing_impact",at,p.yaw(),.8f,1);FxSounds.play("sfx_homing_arrow_impact",at,.8f);}
                else if(p.a()==4 || p.a()==5){
                    FxParticles.burst("fx_sword_hit_cut",at,p.yaw(),p.a()==5?.60f:.50f,1);
                    Foley.play(p.a()==5 ? "axe_contact" : "sword_contact", at, p.a()==5?.75f:.58f, 1f);
                }
                else if(p.b()==1){
                    ExpansionEffects.blackFlashes++;
                    FxSounds.play("sfx_black_flash_impact",at,1);
                    CombatAccents.black(at,p.yaw(),true);
                }
                else if(p.b()==2)CombatAccents.black(at,p.yaw(),false);
                else{FxParticles.burst(p.a()==2?"fx_sword_hit_cut":"fx_punch_hit_burst",at,p.yaw(),.85f,2);FxSounds.play(p.a()==2?"sfx_sword_hit":"sfx_punch_hit_heavy",at,1);}
            }
            case FxPayload.WALL->{FxParticles.wall(at,p.yaw());FxSounds.play("sfx_punch_wall_collision_heavy",at,1);}
            case FxPayload.BLOCK->{FxParticles.burst("fx_sword_block_break_dust",at,p.yaw(),.9f,2);FxParticles.debris("fx_sword_soft_debris",at,8);FxSounds.play("sfx_sword_block_break_soft",at,.65f);}
            case FxPayload.PARRY->{
                if(p.token()<s.parryToken)break;
                int oldState=s.parryState,oldOutcome=s.outcome;s.parryState=p.a();s.outcome=p.b();s.remaining=p.c();
                if(s.parryState==1 && (oldState!=1 || s.parryToken!=p.token())){
                    cancelSword(s); shot(s,"parry_prepare");
                    FxSounds.play("sfx_parry_press",at,.65f);
                    if (e instanceof net.minecraft.client.player.AbstractClientPlayer actor
                            && WeaponClassifier.classify(actor.getMainHandItem())==ChargeKind.SWORD) {
                        SwordGuardPose.begin(actor,p.token());
                    } else {
                        FxParticles.burst("fx_parry_guard_flick",at.add(0,1.3,0),p.yaw(),.8f,1);
                    }
                } else if(s.parryState!=1) SwordGuardPose.end(p.uuid());
                s.parryToken=p.token();
                ExpansionEffects.parry(p,s);
                if(s.parryState==2&&(oldState!=2||oldOutcome!=s.outcome)){cancelSword(s);
                    if(oldState==1)s.deflectedAt=tick;
                    if (s.outcome == ParryStatePayload.PHASE && mc.player != null && mc.player.getUUID().equals(p.uuid())
                            && ThreadLocalRandom.current().nextInt(10) == 0) {
                        FxSounds.playPersonal("sfx_phase_menu");
                    }
                    shot(s,s.outcome==1?"time_stop_begin":"parry_success");FxParticles.burst("fx_parry_success_deflect",at.add(0,1,0),p.yaw(),1.3f,2);FxSounds.play("sfx_parry_success",at,.9f);
                    if(s.outcome==1){Stop stop=new Stop(p);STOPS.put(s.uuid,stop);FxSounds.play("sfx_time_stop_start",at,1);FxSounds.loop(s.uuid,"sfx_time_stop_ambient_loop");FxParticles.stopBegin(stop);}
                }
                if(s.parryState==3&&oldState==1){shot(s,"parry_fail");FxParticles.burst("fx_parry_fail_scuff",at,p.yaw(),.5f,1);FxSounds.play("sfx_parry_fail_subtle",at,.35f);}
                Stop stop=STOPS.get(s.uuid);
                if(stop!=null){stop.remaining=p.c();if(s.parryState!=2||s.outcome!=1){if(stop.ended<0){
                    stop.ended=tick;
                    FxSounds.stop(s.uuid);
                    if (DimensionCutVisualListener.ownsPerfectStop(s.uuid)) STOPS.remove(s.uuid);
                    else {shot(s,"time_stop_end");FxSounds.play("sfx_time_stop_end",stop.center,1);FxParticles.stopEnd(stop);}
                }}}
            }
            case FxPayload.FREEZE->{
                boolean was=s.frozen,next=p.a()!=0;
                if(next&&!was){Pose current=pose(s.uuid,0);s.frozenPose=current!=null?current:s.lastPose;s.frozenAt=tick;s.frozen=true;FxParticles.freeze(s.uuid,at);}
                else if(!next&&was){long held=tick-s.frozenAt;s.shotAt+=held;if(s.readyAt>=0)s.readyAt+=held;s.received+=held;s.sword.thaw(held);ExpansionEffects.thaw(s.uuid,held);s.frozen=false;s.frozenPose=null;}
            }
            case FxPayload.STUN->{s.stun=Math.min(12000,Math.max(0,p.a()));s.held=p.b()!=0;if(s.stun>0||s.held)cancelSword(s);}
            case FxPayload.MICRO -> {
                if(p.token()>s.stepToken){s.stepToken=p.token();if(e instanceof net.minecraft.client.player.AbstractClientPlayer actor)CsprMelee.landed(actor,p.pitch());ExpansionEffects.receive(p);CombatAccents.step(at,p.pitch(),p.scale());
                    if(p.c()==1){ContactMarks.add(at,p.pitch(),p.scale(),true);Foley.play("slip_pass",at.add(Vec3.directionFromRotation(0,p.pitch()).scale(p.scale()*.5)),.46f,1f);}}
            }
            case FxPayload.LOCK -> DuelCrossbow.event(p);
            case FxPayload.SUSANOO_FIRE -> {
                if(p.a()==1) SusanooFireMesh.impact(at);
                if(p.a()==0)Foley.play("fire_launch",at,.66f,1f);
            }
            case FxPayload.SUSANOO_WALL -> CombatAccents.bone(at,p.yaw());
            case FxPayload.PERFECT_STEP -> WorldCombatCues.perfectDodge(p.dimension(), p.entityId(), p.uuid(), p.token(), at, p.yaw());
            case FxPayload.DIMENSION_CUT_EASTER_EGG -> FxSounds.playPersonal(DimensionCutAudioPolicy.EASTER_EGG);
            default->ExpansionEffects.receive(p);
        }
    }
    @SubscribeEvent
    public static void beginSwordFrame(RenderFrameEvent.Pre event) {
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (State state : STATES.values()) {
            if (!state.frozen) state.sword.beginRenderedSlash(tick + partial);
        }
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        ImpactFeel.tick();
        var mc=Minecraft.getInstance();if(mc.level!=level){clear();level=mc.level;}if(mc.level==null||mc.isPaused())return;tick++;
        for(State s:STATES.values()){
            if(!s.frozen&&s.cancelAt>=0&&tick>=s.cancelAt){s.shotAt=tick;s.cancelAt=-1;}
            Entity actor=mc.level.getEntity(s.entityId);
            if(actor==null||!actor.getUUID().equals(s.uuid)||!actor.isAlive()){s.kind=0;s.parryState=0;s.shot=null;s.sword.clear();s.swordItem=null;s.frozenPose=null;FxSounds.stop(s.uuid);Stop stop=STOPS.get(s.uuid);if(stop!=null&&stop.ended<0)stop.ended=tick;continue;}
            if(!s.frozen){
                var sample = swordSample(s, 0);
                if (sample != null && actor instanceof Player player && !holdingSameSword(s, player)) cancelSword(s);
                if (sample != null && (DimensionCutVisualListener.pose(s.uuid, 0) != null || ExpansionEffects.pose(s.uuid, 0) != null)) {
                    // The other skill owns its animation; the old sword press cannot resume underneath it.
                    s.sword.clear();
                    if (s.kind == ChargeKind.SWORD.ordinal()) {
                        s.kind = 0;
                        FxSounds.stop(s.uuid);
                    }
                }
                s.sword.tick(tick, swordKey(s, tick));
            }
            if(s.stun>0&&!s.held)s.stun--;
            if((s.kind==1||s.kind==2)&&tick%5==0){Vec3 at=actor.position();float yaw=actor.getYRot();FxParticles.burst(s.kind==1?"fx_punch_ground_dust_stir":"fx_sword_charge_ground_press",at.add(0,.025,0),yaw,1.6f,1);FxParticles.burst(s.kind==1?"fx_punch_charge_wisps":"fx_sword_charge_air_draw",anchor(actor,"right_fist_anchor",0),yaw,.75f,1);}
        }
        for(Stop stop:STOPS.values())if(stop.active() && !DimensionCutVisualListener.ownsPerfectStop(stop.actor)){
            if(!stop.haltPlayed&&stop.age(0)>=.45){stop.haltPlayed=true;FxSounds.play("sfx_time_stop_clock_halt",stop.center,.85f);}
            if(!stop.countdownPlayed&&stop.remaining<=10){stop.countdownPlayed=true;FxSounds.play("sfx_time_stop_resume_ticks",stop.center,.7f);}
        }
        STOPS.values().removeIf(s->s.ended>=0&&tick-s.ended>24);
        STATES.values().removeIf(s->mc.level.getEntity(s.entityId)==null&&tick-s.received>200);
        ExpansionEffects.tick();
        FxParticles.tick();
        VisualSmoke.tick();
    }
    public static Vec3 anchor(Entity entity,String name,float partial){
        Pose pose=pose(entity.getUUID(),partial);if(pose!=null){RigClip clip=VisualAssets.clips.get(pose.animation());float[] p=clip==null?null:clip.anchor(name,pose.seconds());if(p!=null)return entity.getPosition(partial).add(new Vec3(p[0]/16,p[1]/16,p[2]/16).yRot((float)Math.toRadians(-entity.getYRot())));}
        return entity.getPosition(partial).add(new Vec3(-.35,1.1,.35).yRot((float)Math.toRadians(-entity.getYRot())));
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event){clear();}
    public static void clear(){Foley.clear();ContactMarks.clear();DuelCrossbow.clear();STATES.clear();STOPS.clear();FxParticles.clear();FxSounds.clear();ExpansionEffects.clear();level=null;}
    private ClientEffects(){}
}
