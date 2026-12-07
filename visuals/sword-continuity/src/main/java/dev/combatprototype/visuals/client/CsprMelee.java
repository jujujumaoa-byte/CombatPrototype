package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.zigythebird.playeranim.animation.PlayerAnimResources;
import com.zigythebird.playeranim.animation.PlayerAnimationController;
import com.zigythebird.playeranim.api.PlayerAnimationAccess;
import com.zigythebird.playeranimcore.animation.layered.modifier.SpeedModifier;
import com.zigythebird.playeranimcore.api.firstPerson.FirstPersonMode;
import com.zigythebird.playeranimcore.enums.PlayState;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.network.MeleeVisualPayload;
import dev.combatprototype.network.MeleeVisualPayload.Move;
import dev.combatprototype.network.MeleeVisualPayload.Phase;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.visuals.VisualsMod;
import java.util.HashMap;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** One presentation layer per visible actor. No movement, combat input, damage, or client prediction. */
@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
public final class CsprMelee {
    private record Playing(AbstractClientPlayer actor, PlayerAnimationController layer,MeleeVisualPayload cue,Item item,int slot,int began,int until){
        void detach(){PlayerAnimationAccess.getPlayerAnimManager(actor).removeLayer(layer);layer.stop();}
        boolean valid(){return item==actor.getMainHandItem().getItem() && (slot<0 || slot==actor.getInventory().selected) && allowed(actor,cue) && !RepresentativePose.interruptsMelee(actor,cue);}
    }
    private static final HashMap<UUID,Playing> active=new HashMap<>();
    public static long started,struck,firstPersonSamples;
    @EventBusSubscriber(modid=VisualsMod.ID,bus=EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
    public static final class Setup {@SubscribeEvent public static void setup(FMLClientSetupEvent event){MeleeVisualPayload.clientReceiver=CsprMelee::receive;
        dev.combatprototype.client.ClientBodyslamFocus.faceSocket=SlamBodyLight::face;
        dev.combatprototype.client.bodyslam.BodyslamImpactRenderer.drawCast=p->p.timing()!=dev.combatprototype.ultimate.BodyslamTimeline.B;
        dev.combatprototype.client.bodyslam.BodyslamImpactRenderer.showImpactGraphics=VisualConfig.TRIAL_EFFECTS::get;dev.combatprototype.client.TrialPoseView.articulatedStep=actor->VisualAssets.ready && VisualConfig.ANIMATIONS.get();dev.combatprototype.client.TrialPoseView.stepSound=Foley::step;
        dev.combatprototype.client.bodyslam.BodyslamAudio.contact=ImpactFeel::slam;
            dev.combatprototype.client.susanoo.SusanooRenderLayer.FrameHooks.sound=(name,at)->{if(name.equals("eye_glint"))CombatScreenFx.contact(at,"eye");Foley.play(name,at,name.equals("palm_close")?.94f:name.equals("eye_glint")?.81f:.47f,1f);};
        dev.combatprototype.client.bodyslam.BodyslamImpactRenderer.playMiss=at->Foley.play("slam_miss",at,.35f,.91f);
        dev.combatprototype.client.bodyslam.BodyslamImpactRenderer.playImpact=(at,superSlam)->{Foley.play(superSlam?"slam_super":"slam_ground",at,superSlam?.94f:.75f,1f);return true;};}}
    private static boolean allowed(AbstractClientPlayer p,MeleeVisualPayload cue){
        if(dev.combatprototype.client.ClientBodyslamState.isControlled(p) || dev.combatprototype.client.ClientFreezeState.isFrozen(p))return false;
        if(!VisualConfig.ANIMATIONS.get() || !p.isAlive() || p.isRemoved() || p.isSpectator() || p.isUsingItem() || p.isSleeping())return false;
        if(cue.move()==Move.SWORD ? WeaponClassifier.classify(p.getMainHandItem())!=ChargeKind.SWORD : !p.getMainHandItem().isEmpty())return false;
        var id=p.getUUID();var s=ClientEffects.STATES.get(id);
        if(s!=null && (s.frozen || s.held || s.stun>0 || s.parryState==1 || s.chargeToken>cue.token()))return false;
        if(DimensionCutVisualListener.pose(id,0)!=null || ExpansionEffects.pose(id,0)!=null)return false;
        var sword=ClientEffects.swordPose(id,0);if(sword!=null)return cue.move()==Move.SWORD && (sword.stage()==SwordChargePose.Stage.CANCEL_TRANSITION || s!=null && s.kind==ChargeKind.SWORD.ordinal() && s.chargeToken==cue.token() && (sword.stage()==SwordChargePose.Stage.CHARGE_START || sword.stage()==SwordChargePose.Stage.CHARGE_HOLD));
        var old=ClientEffects.pose(id,0);if(old==null)return true;
        return cue.move()!=Move.SWORD && old.animation().startsWith("anim_player_punch_") && (old.segment().equals("charge_cancel") || old.segment().equals("release") || old.segment().equals("recover") || s!=null && s.chargeToken==cue.token() && s.kind==ChargeKind.PUNCH.ordinal());
    }
    private static final class Rhythm {
        long token=-1;
        boolean alternate, next;
        MeleeVisualPayload.Move family;
        int landed=-100,lastStrike=-100;
        boolean landedOnLeft;
    }
    private static final java.util.WeakHashMap<AbstractClientPlayer,Rhythm> rhythm=new java.util.WeakHashMap<>();
    static void landed(AbstractClientPlayer actor,float direction){
        var beat=rhythm.computeIfAbsent(actor,p->new Rhythm());
        double side=Math.sin(Math.toRadians(direction-actor.yBodyRot));
        if(Math.abs(side)<.35)return;
        beat.landed=actor.tickCount;
        beat.landedOnLeft=side>0;
    }
    private static String clip(AbstractClientPlayer p,MeleeVisualPayload cue){
        var beat=rhythm.computeIfAbsent(p,actor->new Rhythm());
        if(beat.family!=cue.move()) {beat.family=cue.move();beat.next=false;}
        if(beat.token!=cue.token()){
            beat.token=cue.token();
            if(cue.move()==Move.SWORD && p.tickCount-beat.lastStrike>25)beat.next=false;
            boolean justLanded=p.tickCount>=beat.landed && p.tickCount-beat.landed<=6;
            beat.alternate=justLanded ? beat.landedOnLeft==(p.getMainArm()==net.minecraft.world.entity.HumanoidArm.RIGHT) : beat.next;
            if(justLanded)beat.landed=-100;
        }
        if(cue.phase()==Phase.STRIKE){beat.next=!beat.alternate;beat.lastStrike=p.tickCount;}
        String returning=beat.alternate && cue.move()!=Move.HEAVY ? "_return" : "";
        String prefix=cue.move()==Move.SWORD && VisualConfig.SWORD_SWING.get()==VisualConfig.Swing.LEGACY?"legacy_cspr_":"cspr_";
        return prefix+cue.move().name().toLowerCase(Locale.ROOT)+returning+(cue.phase()==Phase.SET?"_set":"_strike");
    }
    private static void remove(UUID id){var v=active.remove(id);if(v!=null)v.detach();}
    private static boolean prototypePunch(MeleeVisualPayload cue) {
        return cue.phaseTicks() > 0 && cue.move() != Move.SWORD;
    }

    private static float prototypePunchSpeed(MeleeVisualPayload cue) {
        if (cue.phase() == Phase.SET) {
            return cue.move() == Move.HEAVY ? 4f / cue.phaseTicks() : 1f;
        }
        int authoredTicks = cue.move() == Move.HEAVY ? 13 : 8;
        return authoredTicks / (cue.phaseTicks() + 1f);
    }

    private static void receive(MeleeVisualPayload cue){
        var mc=Minecraft.getInstance(); if(mc.level==null || !mc.level.dimension().location().equals(cue.dimension()) || !(mc.level.getEntity(cue.entityId()) instanceof AbstractClientPlayer p) || !p.getUUID().equals(cue.actor()))return;
        var old=active.get(cue.actor());if(old!=null && old.actor!=p){remove(cue.actor());old=null;}
        if(old!=null && old.cue.token()>cue.token())return;
        if(cue.phase()==Phase.CANCEL){if(old!=null && old.cue.token()==cue.token())remove(cue.actor());return;}
        if (RepresentativePose.rejectsMeleeCue(p, cue)) {
            if (old != null && (old.cue.token() == cue.token() || RepresentativePose.interruptsMelee(p, old.cue)))
                remove(cue.actor());
            return;
        }
        if(old!=null && old.cue.token()==cue.token() && (old.cue.phase()==Phase.STRIKE || old.cue.phase()==cue.phase()))return;
        boolean swordHandoff=old!=null && old.cue.move()==Move.SWORD && cue.move()==Move.SWORD
                && old.cue.token()==cue.token() && old.cue.phase()==Phase.SET && cue.phase()==Phase.STRIKE
                && old.valid() && p.tickCount<old.until && VisualConfig.SWORD_SWING.get()==VisualConfig.Swing.V2;
        int strikeTicks = cue.phaseTicks() > 0 ? cue.phaseTicks() : switch(cue.move()){case JAB->8;case SWORD->12;case HEAVY->13;};
        if(!swordHandoff)remove(cue.actor());
        if(!allowed(p,cue)){remove(cue.actor());return;}
        if(cue.move()==Move.SWORD && VisualConfig.SWORD_SWING.get()==VisualConfig.Swing.BASE)return;
        var id=ResourceLocation.fromNamespaceAndPath("combatprototype_cspr",clip(p,cue));
        if(PlayerAnimResources.getAnimation(id)==null)return;
        // At contact the SET clip is still holding its last authored key. Replace the
        // animation on the same layer so neither the base pose nor a second arm layer intervenes.
        if(swordHandoff && old.layer.triggerAnimation(id)){
            active.put(cue.actor(),new Playing(p,old.layer,cue,old.item,old.slot,p.tickCount,p.tickCount+strikeTicks+1));
            struck++;
            BladeStroke.whoosh(p,false);
            return;
        }
        if(swordHandoff)remove(cue.actor());
        var layer=new PlayerAnimationController(p,(a,d,state)->PlayState.STOP){@Override public boolean isActive(){return super.isActive() && allowed(p,cue) && !RepresentativePose.interruptsMelee(p,cue);}};
        layer.setFirstPersonMode(FirstPersonMode.DISABLED);
        if (prototypePunch(cue)) layer.addModifierLast(new SpeedModifier(prototypePunchSpeed(cue)));
        CsprPreview.followMainHand(layer, p);
        if(!layer.triggerAnimation(id))return;
        PlayerAnimationAccess.getPlayerAnimManager(p).addAnimLayer(8080,layer);
        int ticks=cue.phase()==Phase.SET ? (cue.phaseTicks()>0 ? cue.phaseTicks() : cue.move()==Move.SWORD?6:4)+3 : strikeTicks;
        active.put(cue.actor(),new Playing(p,layer,cue,p.getMainHandItem().getItem(),mc.player==p?p.getInventory().selected:-1,p.tickCount,p.tickCount+ticks+1));
        if(cue.phase()==Phase.SET)started++;else{struck++;if(cue.move()==Move.SWORD)BladeStroke.whoosh(p,false);clearOldPunch(cue.actor(),cue.token());}
    }
    static void clearOldPunch(UUID actor,long token){var v=active.get(actor);var s=ClientEffects.STATES.get(actor);
        if(v!=null && v.cue.token()==token && v.cue.phase()==Phase.STRIKE && v.cue.move()==Move.HEAVY && s!=null && s.chargeToken==token && "punch_release".equals(s.shot))s.shot=null;}
    static MeleeVisualPayload.Move swing(AbstractClientPlayer p){var v=active.get(p.getUUID());
        return v!=null && v.actor==p && v.cue.phase()==Phase.STRIKE && !prototypePunch(v.cue) && v.valid()?v.cue.move():null;}
    static boolean cutting(AbstractClientPlayer p,float partial){
        var v=active.get(p.getUUID());
        if(v==null || v.actor!=p || v.cue.move()!=Move.SWORD || !v.valid())return false;
        float elapsed=p.tickCount+partial-v.began;
        return v.cue.phase()==Phase.SET ? elapsed>=4.65f && elapsed<=6 : elapsed<=1.65f;
    }
    public static boolean owns(AbstractClientPlayer p){var v=active.get(p.getUUID());return v!=null && v.actor==p && v.valid();}
    static boolean authoredSword(AbstractClientPlayer actor){var playing=active.get(actor.getUUID());return playing!=null && playing.cue.move()==Move.SWORD && VisualConfig.SWORD_SWING.get()==VisualConfig.Swing.V2 && owns(actor);}
    static boolean applyHand(AbstractClientPlayer p,InteractionHand hand,PoseStack pose){var v=active.get(p.getUUID());if(v==null || !owns(p))return false;
        boolean sampled=CsprPreview.wrist(v.layer,p,hand,pose,v.cue.move()==Move.SWORD);if(sampled)firstPersonSamples++;return sampled;}
    @SubscribeEvent public static void tick(ClientTickEvent.Post e){Foley.tick();var l=Minecraft.getInstance().level;active.values().removeIf(v->{boolean clear=l!=v.actor.level() || v.actor.tickCount>=v.until || !v.valid();if(clear)v.detach();return clear;});}
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){active.values().forEach(Playing::detach);active.clear();rhythm.clear();}
    private CsprMelee(){}
}
