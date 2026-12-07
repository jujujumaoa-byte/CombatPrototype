package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.zigythebird.playeranim.animation.PlayerAnimationController;
import com.zigythebird.playeranim.animation.PlayerAnimResources;
import com.zigythebird.playeranim.api.PlayerAnimationAccess;
import com.zigythebird.playeranimcore.api.firstPerson.FirstPersonMode;
import com.zigythebird.playeranimcore.enums.PlayState;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.network.AxeVisualPayload;
import dev.combatprototype.network.AxeDefenseInputPayload;
import net.neoforged.neoforge.network.PacketDistributor;
import dev.combatprototype.network.AxeVisualPayload.Phase;
import dev.combatprototype.visuals.VisualsMod;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Optional player-owned animation layer. It cannot send combat input or cause damage. */
@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
public final class CsprAxe {
    private record Playing(AbstractClientPlayer owner, PlayerAnimationController layer,long token,Phase phase,int began,int until) {
        void detach(){PlayerAnimationAccess.getPlayerAnimManager(owner).removeLayer(layer);layer.stop();}
        boolean guards(){return phase==Phase.READY || phase==Phase.PERFECT || phase==Phase.BLOCK || phase==Phase.HOLD_CONTACT;}
        boolean visible(){return !RepresentativePose.replacesAxe(owner) && (!guards() || !RepresentativePose.suppressesAxe(owner, token));}
    }
    private static final Map<UUID,Playing> active=new HashMap<>();
    private static final Map<AbstractClientPlayer,Integer> equipUntil = new java.util.WeakHashMap<>();
    private CsprAxe(){}
    public static boolean ownsEquip(){return VisualConfig.ANIMATIONS.get() && VisualConfig.AXE_SWING.get()==VisualConfig.Swing.V2;}
    public static boolean ownsEquip(net.minecraft.world.entity.LivingEntity actor){
        return actor instanceof AbstractClientPlayer && AxeDefense.isAxe(actor.getMainHandItem()) && ownsEquip();
    }
    @EventBusSubscriber(modid=VisualsMod.ID,bus=EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
    public static final class Setup {
        @SubscribeEvent public static void setup(FMLClientSetupEvent event){AxeVisualPayload.clientReceiver=CsprAxe::receive;}
    }
    private static boolean eligible(AbstractClientPlayer p){
        var state=ClientEffects.STATES.get(p.getUUID());
        return !dev.combatprototype.client.ClientFreezeState.isFrozen(p) && !dev.combatprototype.client.ClientBodyslamState.isControlled(p)
                && (state==null || !state.frozen && !state.held && state.stun<=0) && p.isAlive() && !p.isRemoved() && !p.isSpectator() && !p.isSleeping() && !p.isUsingItem()
                && AxeDefense.isAxe(p.getMainHandItem()) && ClientEffects.pose(p.getUUID(),0)==null
                && ClientEffects.swordPose(p.getUUID(),0)==null;
    }
    private static void remove(UUID id){var v=active.remove(id);if(v!=null)v.detach();}
    private static void start(AbstractClientPlayer p,long token,Phase phase,String clip,int ticks){
        if(RepresentativePose.replacesAxe(p))return;
        var previous=active.get(p.getUUID());
        if(phase==Phase.CHOP || phase==Phase.TRIAL_CHOP){
            var mode=VisualConfig.AXE_SWING.get();
            if(mode==VisualConfig.Swing.BASE)return;
            if(mode==VisualConfig.Swing.LEGACY && phase==Phase.CHOP)clip="legacy_cspr_axe_chop";
        }
        if(!VisualConfig.ANIMATIONS.get())return;
        boolean follow=phase==Phase.CHOP && ownsEquip() && previous!=null && previous.owner==p
                && previous.phase==Phase.CHOP && p.tickCount-previous.began<=12;
        if(follow)clip="cspr_axe_chop_follow";
        var id=ResourceLocation.fromNamespaceAndPath("combatprototype_cspr",clip);
        if(PlayerAnimResources.getAnimation(id)==null)return;
        remove(p.getUUID());
        var c=new PlayerAnimationController(p,(a,d,s)->PlayState.STOP){
            @Override public boolean isActive(){
                var playing=active.get(p.getUUID());
                return super.isActive() && (playing==null || playing.layer!=this || playing.visible());
            }
        };c.setFirstPersonMode(FirstPersonMode.DISABLED);
        CsprPreview.followMainHand(c, p);
        if(!c.triggerAnimation(id))return;
        PlayerAnimationAccess.getPlayerAnimManager(p).addAnimLayer(8080,c);
        if(phase==Phase.CHOP) BladeStroke.whoosh(p,true);
        active.put(p.getUUID(),new Playing(p,c,token,phase,p.tickCount,p.tickCount+Math.max(1,Math.min(12000,ticks))+1));
    }
    private static void receive(AxeVisualPayload cue){
        var mc=Minecraft.getInstance(); var level=mc.level;
        if(level==null || !level.dimension().location().equals(cue.dimension()))return;
        if(!(level.getEntity(cue.entityId()) instanceof AbstractClientPlayer p) || !p.getUUID().equals(cue.actor()))return;
        var old=active.get(cue.actor());
        if(old!=null && old.owner!=p){remove(cue.actor());old=null;}
        if(cue.phase()==Phase.TRIAL_CANCEL){if(old!=null && (old.phase==Phase.TRIAL_CHOP||old.phase==Phase.TRIAL_COUNTER_CLEAVE) && old.token==cue.token())remove(cue.actor());return;}
        if(old!=null && old.token==cue.token() && old.phase==cue.phase() && (old.phase==Phase.TRIAL_CHOP || old.phase==Phase.TRIAL_COUNTER_CLEAVE))return;
        if ((cue.phase()==Phase.READY || cue.phase()==Phase.PERFECT || cue.phase()==Phase.BLOCK || cue.phase()==Phase.HOLD_CONTACT)
                && RepresentativePose.suppressesAxe(p,cue.token())) {
            if (old != null && (old.guards() && old.token==cue.token() || RepresentativePose.replacesAxe(p))) remove(cue.actor());
            if (cue.phase()!=Phase.READY) contact(p,cue.phase(),cue.side());
            return;
        }
        if(cue.phase()==Phase.END){
            if(old!=null && old.token==cue.token() && old.guards()){
                if(eligible(p) && VisualConfig.AXE_SWING.get()==VisualConfig.Swing.V2)
                    start(p,cue.token(),Phase.END,"cspr_axe_lower",8);
                else remove(cue.actor());
            }
            return;
        }
        if(!eligible(p)){remove(cue.actor());return;}
        switch(cue.phase()){
            case READY -> start(p,cue.token(),cue.phase(),"cspr_axe_ready",cue.ticks());
            case PERFECT,BLOCK -> {
                if(old!=null && old.guards() && (old.token!=cue.token() || old.phase!=Phase.READY))return;
                start(p,cue.token(),cue.phase()==Phase.BLOCK?Phase.HOLD_CONTACT:Phase.PERFECT,
                        cue.phase()==Phase.PERFECT?"cspr_axe_precision_deflect":"cspr_axe_guard_contact",cue.ticks());
                contact(p,cue.phase(),cue.side());
            }
            case HOLD_CONTACT -> {
                if (old!=null && (old.token!=cue.token() || !old.guards())) return;
                if (old!=null && old.until>p.tickCount)
                    start(p,old.token,Phase.HOLD_CONTACT,"cspr_axe_guard_contact",Math.max(1,old.until-p.tickCount-1));
                contact(p,cue.phase(),cue.side());
            }
            case POWER -> {if(old==null || old.token==cue.token())start(p,cue.token(),cue.phase(),"cspr_axe_counter_ready",cue.ticks());}
            case COUNTER_CLEAVE -> start(p,cue.token(),cue.phase(),"cspr_axe_counter_cleave",13);
            case TRIAL_COUNTER_CLEAVE -> start(p,cue.token(),cue.phase(),"cspr_axe_counter_trial",18);
            case CHOP -> {if(old==null || !old.guards())start(p,cue.token(),cue.phase(),"cspr_axe_chop",cue.ticks());}
            case TRIAL_CHOP -> {if(old==null || !old.guards())start(p,cue.token(),cue.phase(),"cspr_axe_trial",cue.ticks());}
            default -> {}
        }
    }
    static Phase posePhase(AbstractClientPlayer p){var v=active.get(p.getUUID());return v!=null && v.owner==p && eligible(p) && v.visible()?v.phase:null;}

    static boolean blocksRepresentative(AbstractClientPlayer player, long axeToken) {
        var playing = active.get(player.getUUID());
        return playing != null && playing.owner == player && playing.until > player.tickCount
                && eligible(player) && axeToken < 0 && playing.phase != Phase.END;
    }

    /** The vanilla chest, head and arms are sibling parts. Attach their pivots after PAL samples the swing. */
    public static void alignSwingBody(AbstractClientPlayer player, PlayerModel<?> model) {
        Playing swing = active.get(player.getUUID());
        if (swing == null || swing.owner != player || (swing.phase != Phase.CHOP && swing.phase != Phase.TRIAL_CHOP && swing.phase != Phase.COUNTER_CLEAVE && swing.phase != Phase.TRIAL_COUNTER_CLEAVE && swing.phase != Phase.POWER && !swing.guards())
                || !ownsEquip() || !eligible(player) || !swing.visible()) return;

        ModelPart chest = model.body;
        var bind = chest.getInitialPose();
        float length = (model.leftLeg.getInitialPose().y + model.rightLeg.getInitialPose().y) * .5f - bind.y;
        var rotation = new Quaternionf().rotationZYX(chest.zRot, chest.yRot, chest.xRot);
        var top = new Vector3f(0f, -length * chest.yScale, 0f).rotate(rotation);
        top.add((model.leftLeg.x + model.rightLeg.x) * .5f,
                (model.leftLeg.y + model.rightLeg.y) * .5f,
                (model.leftLeg.z + model.rightLeg.z) * .5f);

        // Retain the sampled look and the neck offset from the current stance.
        model.head.x += top.x - chest.x;
        model.head.y += top.y - chest.y;
        model.head.z += top.z - chest.z;
        attachShoulder(model.leftArm, chest, top, rotation);
        attachShoulder(model.rightArm, chest, top, rotation);
        chest.setPos(top.x, top.y, top.z);

        model.hat.copyFrom(model.head);
        model.jacket.copyFrom(chest);
        model.leftSleeve.copyFrom(model.leftArm);
        model.rightSleeve.copyFrom(model.rightArm);
    }

    private static void attachShoulder(ModelPart arm, ModelPart chest, Vector3f top,
                                       Quaternionf rotation) {
        var socket = arm.getInitialPose();
        var bind = chest.getInitialPose();
        var target = new Vector3f((socket.x - bind.x) * chest.xScale, (socket.y - bind.y) * chest.yScale,
                (socket.z - bind.z) * chest.zScale).rotate(rotation).add(top);
        arm.setPos(target.x, target.y, target.z);
    }

    public static void applySupportStep(net.minecraft.client.model.PlayerModel<?> model,
                                        net.minecraft.world.entity.LivingEntity entity,float partial){
        if(!(entity instanceof AbstractClientPlayer actor) || !eligible(actor) || !ownsEquip())return;
        var playing=active.get(actor.getUUID());
        if(playing==null || playing.owner!=actor || (playing.phase!=Phase.CHOP && playing.phase!=Phase.TRIAL_CHOP) || !playing.visible())return;
        float age=actor.tickCount-playing.began+partial-(playing.phase==Phase.TRIAL_CHOP?4:0);
        float weight=net.minecraft.util.Mth.clamp((age-1)/3f,0,1)*net.minecraft.util.Mth.clamp((11-age)/4f,0,1);
        var leg=actor.getMainArm()==net.minecraft.world.entity.HumanoidArm.RIGHT?model.leftLeg:model.rightLeg;
        var pants=actor.getMainArm()==net.minecraft.world.entity.HumanoidArm.RIGHT?model.leftPants:model.rightPants;
        leg.xRot+=weight*.09f;
        pants.xRot=leg.xRot;
    }
    static boolean cutting(AbstractClientPlayer player,float partial) {
        var shot=active.get(player.getUUID());
        if(shot==null || shot.owner!=player || !eligible(player) || !shot.visible())return false;
        float elapsed=player.tickCount-shot.began+partial;
        return shot.phase==Phase.COUNTER_CLEAVE && elapsed<=10 || shot.phase==Phase.TRIAL_COUNTER_CLEAVE && elapsed>=3 && elapsed<=13 || shot.phase==Phase.CHOP && elapsed<=2 || shot.phase==Phase.TRIAL_CHOP && elapsed>=4.7f && elapsed<=7.3f;
    }
    private static void contact(AbstractClientPlayer p,Phase phase,float side){
        boolean strong=phase==Phase.PERFECT, held=phase==Phase.HOLD_CONTACT;
        var forward=Vec3.directionFromRotation(0,p.yBodyRot);var right=new Vec3(-forward.z,0,forward.x);
        var at=CsprSockets.edgeOr(p,p.position().add(0,p.getBbHeight()*.70,0).add(forward.scale(.49)).add(right.scale(.33*side)));
        var level=Minecraft.getInstance().level;if(level==null)return;
        Foley.play(strong ? "parry" : "block", at, strong ? .75f : held ? .22f : .48f, held ? .89f : 1f);
    }
    @SubscribeEvent public static void miss(PlayerInteractEvent.LeftClickEmpty event){
        var mc=Minecraft.getInstance();if(mc.player==null || event.getEntity()!=mc.player || !eligible(mc.player))return;
        var old=active.get(mc.player.getUUID());
        if(old!=null && old.guards())return;
        boolean power=old!=null && (old.phase==Phase.POWER || old.phase==Phase.COUNTER_CLEAVE || old.phase==Phase.TRIAL_COUNTER_CLEAVE);
        boolean trial=dev.combatprototype.config.CombatConfig.AXE_WINDUP.get();
        if(!power)start(mc.player,0,trial?Phase.TRIAL_CHOP:Phase.CHOP,trial?"cspr_axe_trial":"cspr_axe_chop",trial?20:16);
        if(mc.getConnection()!=null && mc.getConnection().hasChannel(AxeDefenseInputPayload.TYPE))
            PacketDistributor.sendToServer(new AxeDefenseInputPayload(0,AxeDefenseInputPayload.AIR_SWING));
    }
    static boolean applyHand(AbstractClientPlayer p,InteractionHand hand,PoseStack pose){
        var v=active.get(p.getUUID());return v!=null && v.owner==p && eligible(p) && v.visible() && CsprPreview.wrist(v.layer,p,hand,pose,true,v.guards());
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post e){
        for(var playing:active.values()) if(playing.phase==Phase.TRIAL_CHOP && playing.owner.tickCount-playing.began==5) BladeStroke.whoosh(playing.owner,true);
        var l=Minecraft.getInstance().level;active.values().removeIf(v->{
            var p=v.owner;boolean clear=l==null || l!=p.level() || v.until<=p.tickCount || !eligible(p) || !VisualConfig.ANIMATIONS.get() || !v.visible();
            if(clear)v.detach();return clear;});
        if(l==null || !VisualConfig.ANIMATIONS.get() || VisualConfig.AXE_SWING.get()!=VisualConfig.Swing.V2){
            equipUntil.clear();
            return;
        }
        for(var actor:l.players()){
            var guard=active.get(actor.getUUID());
            if(guard!=null && (guard.phase==Phase.HOLD_CONTACT || guard.phase==Phase.PERFECT) && actor.tickCount-guard.began>=6)
                start(actor,guard.token,Phase.BLOCK,"cspr_axe_guard",Math.max(1,guard.until-actor.tickCount-1));
            if(!AxeDefense.isAxe(actor.getMainHandItem())){equipUntil.remove(actor);continue;}
            int end=equipUntil.computeIfAbsent(actor,p->p.tickCount+38);
            if(actor.tickCount<end && eligible(actor) && !active.containsKey(actor.getUUID()))
                start(actor,0,Phase.END,"cspr_axe_equip",Math.min(18,end-actor.tickCount));
        }
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){active.values().forEach(Playing::detach);active.clear();equipUntil.clear();}
}
