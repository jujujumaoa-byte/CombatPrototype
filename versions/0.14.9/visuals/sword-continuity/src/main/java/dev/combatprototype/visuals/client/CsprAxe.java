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

/** Optional player-owned animation layer. It cannot send combat input or cause damage. */
@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
public final class CsprAxe {
    private record Playing(AbstractClientPlayer owner, PlayerAnimationController layer,long token,Phase phase,int began,int until) {
        void detach(){PlayerAnimationAccess.getPlayerAnimManager(owner).removeLayer(layer);layer.stop();}
        boolean guards(){return phase==Phase.READY || phase==Phase.PERFECT || phase==Phase.BLOCK;}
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
        var previous=active.get(p.getUUID());
        if(phase==Phase.CHOP || phase==Phase.TRIAL_CHOP){
            var mode=VisualConfig.AXE_SWING.get();
            if(mode==VisualConfig.Swing.BASE)return;
            if(mode==VisualConfig.Swing.LEGACY && phase==Phase.CHOP)clip="legacy_cspr_axe_chop";
        }
        if(!VisualConfig.ANIMATIONS.get())return;
        var id=ResourceLocation.fromNamespaceAndPath("combatprototype_cspr",clip);
        if(PlayerAnimResources.getAnimation(id)==null)return;
        if(phase==Phase.CHOP && ownsEquip() && previous!=null && previous.owner==p && !previous.guards()){
            var fade=com.zigythebird.playeranimcore.animation.layered.modifier.AbstractFadeModifier.standardFadeIn(
                    2,com.zigythebird.playeranimcore.easing.EasingType.EASE_OUT_SINE);
            if(previous.layer.replaceAnimationWithFade(fade,id,true)){
                active.put(p.getUUID(),new Playing(p,previous.layer,token,phase,p.tickCount,p.tickCount+ticks+1));
                BladeStroke.whoosh(p,true);
                return;
            }
        }
        remove(p.getUUID());
        var c=new PlayerAnimationController(p,(a,d,s)->PlayState.STOP);c.setFirstPersonMode(FirstPersonMode.DISABLED);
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
        if(cue.phase()==Phase.TRIAL_CANCEL){if(old!=null && old.phase==Phase.TRIAL_CHOP && old.token==cue.token())remove(cue.actor());return;}
        if(old!=null && old.token==cue.token() && old.phase==cue.phase() && old.phase==Phase.TRIAL_CHOP)return;
        if(cue.phase()==Phase.END){
            if(old!=null && old.token==cue.token() && old.guards()){
                if(eligible(p) && VisualConfig.AXE_SWING.get()==VisualConfig.Swing.V2)
                    start(p,cue.token(),Phase.POWER,"cspr_axe_lower",8);
                else remove(cue.actor());
            }
            return;
        }
        if(!eligible(p)){remove(cue.actor());return;}
        switch(cue.phase()){
            case READY -> start(p,cue.token(),cue.phase(),"cspr_axe_ready",cue.ticks());
            case PERFECT,BLOCK -> {
                if(old!=null && old.guards() && (old.token!=cue.token() || old.phase!=Phase.READY))return;
                start(p,cue.token(),cue.phase(),cue.phase()==Phase.PERFECT?"cspr_axe_parry":"cspr_axe_guard",cue.ticks());contact(p,cue.phase(),cue.side());
            }
            case HOLD_CONTACT -> {
                if (old!=null && (old.token!=cue.token() || !old.guards())) return;
                if (old!=null && old.until>p.tickCount)
                    start(p,old.token,Phase.BLOCK,"cspr_axe_guard",Math.max(1,old.until-p.tickCount-1));
                contact(p,cue.phase(),cue.side());
            }
            case POWER -> {if(old==null || old.token==cue.token())start(p,cue.token(),cue.phase(),"cspr_axe_lower",cue.ticks());}
            case CHOP -> {if(old==null || !old.guards())start(p,cue.token(),cue.phase(),"cspr_axe_chop",cue.ticks());}
            case TRIAL_CHOP -> {if(old==null || !old.guards())start(p,cue.token(),cue.phase(),"cspr_axe_trial",cue.ticks());}
            default -> {}
        }
    }
    static Phase posePhase(AbstractClientPlayer p){var v=active.get(p.getUUID());return v!=null && v.owner==p && eligible(p)?v.phase:null;}
    static boolean cutting(AbstractClientPlayer player,float partial) {
        var shot=active.get(player.getUUID());
        if(shot==null || shot.owner!=player || !eligible(player))return false;
        float elapsed=player.tickCount-shot.began+partial;
        return shot.phase==Phase.CHOP && elapsed<=2 || shot.phase==Phase.TRIAL_CHOP && elapsed>=4.7f && elapsed<=7.3f;
    }
    private static void contact(AbstractClientPlayer p,Phase phase,float side){
        boolean strong=phase==Phase.PERFECT, held=phase==Phase.HOLD_CONTACT;
        var forward=Vec3.directionFromRotation(0,p.yBodyRot);var right=new Vec3(-forward.z,0,forward.x);
        var at=CsprSockets.edgeOr(p,p.position().add(0,p.getBbHeight()*.70,0).add(forward.scale(.49)).add(right.scale(.33*side)));
        var level=Minecraft.getInstance().level;if(level==null)return;
        int count=Math.min(VisualConfig.PARTICLE_BUDGET.get(),strong?7:held?2:4);
        for(int i=0;i<count;i++)level.addParticle(strong?ParticleTypes.ELECTRIC_SPARK:ParticleTypes.CRIT,at.x,at.y,at.z,
                (level.random.nextDouble()-.5)*.13, level.random.nextDouble()*.10,(level.random.nextDouble()-.5)*.13);
        Foley.play(strong ? "parry" : "block", at, strong ? .75f : held ? .22f : .48f, held ? .89f : 1f);
    }
    @SubscribeEvent public static void miss(PlayerInteractEvent.LeftClickEmpty event){
        var mc=Minecraft.getInstance();if(mc.player==null || event.getEntity()!=mc.player || !eligible(mc.player))return;
        var old=active.get(mc.player.getUUID());
        if(old!=null && old.guards())return;
        boolean trial=dev.combatprototype.config.CombatConfig.AXE_WINDUP.get();
        start(mc.player,0,trial?Phase.TRIAL_CHOP:Phase.CHOP,trial?"cspr_axe_trial":"cspr_axe_chop",trial?20:16);
        if(mc.getConnection()!=null && mc.getConnection().hasChannel(AxeDefenseInputPayload.TYPE))
            PacketDistributor.sendToServer(new AxeDefenseInputPayload(0,AxeDefenseInputPayload.AIR_SWING));
    }
    static boolean applyHand(AbstractClientPlayer p,InteractionHand hand,PoseStack pose){
        var v=active.get(p.getUUID());return v!=null && v.owner==p && eligible(p) && CsprPreview.wrist(v.layer,p,hand,pose,true,v.guards());
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post e){
        for(var playing:active.values()) if(playing.phase==Phase.TRIAL_CHOP && playing.owner.tickCount-playing.began==5) BladeStroke.whoosh(playing.owner,true);
        var l=Minecraft.getInstance().level;active.values().removeIf(v->{
            var p=v.owner;boolean clear=l==null || l!=p.level() || v.until<=p.tickCount || !eligible(p) || !VisualConfig.ANIMATIONS.get();
            if(clear)v.detach();return clear;});
        if(l==null || !VisualConfig.ANIMATIONS.get() || VisualConfig.AXE_SWING.get()!=VisualConfig.Swing.V2){
            equipUntil.clear();
            return;
        }
        for(var actor:l.players()){
            if(!AxeDefense.isAxe(actor.getMainHandItem())){equipUntil.remove(actor);continue;}
            int end=equipUntil.computeIfAbsent(actor,p->p.tickCount+38);
            if(actor.tickCount<end && eligible(actor) && !active.containsKey(actor.getUUID()))
                start(actor,0,Phase.END,"cspr_axe_equip",Math.min(18,end-actor.tickCount));
        }
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){active.values().forEach(Playing::detach);active.clear();equipUntil.clear();}
}
