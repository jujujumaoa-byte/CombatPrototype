package dev.combatprototype.visuals;

import dev.combatprototype.attack.ContactCue;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.attack.SwordSlashHandler;

import dev.combatprototype.attack.CombatDamageSources;
import dev.combatprototype.attack.TimeStopGrabEvent;
import dev.combatprototype.attack.ManualPunchResolvedEvent;
import dev.combatprototype.attack.BreakRanksEvent;
import dev.combatprototype.crossbow.CrossbowLockEvent;
import dev.combatprototype.crossbow.HomingArrows;
import dev.combatprototype.defense.MicroDodgeEvent;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.network.*;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid=VisualsMod.ID)
public final class VisualServer {
    private static long sequence;
    private record Key(UUID uuid,int action){}
    private static final Map<Key,String> DEDUP=new HashMap<>();
    private record Origin(Vec3 center,float radius){}
    private static final Map<UUID,Origin> ORIGINS=new HashMap<>();
    private static final java.util.Set<UUID> GUIDED=new java.util.HashSet<>();
    public static void timeStopCreated(ServerPlayer player,Vec3 center,double radius){ORIGINS.put(player.getUUID(),new Origin(center,(float)radius));}
    private record SwordCharge(long token, int ticks, int required, long observedAt) {}
    private record SwordWindup(long token, long tick) {}
    private static final Map<UUID, SwordCharge> SWORD_CHARGES = new HashMap<>();
    private static final Map<UUID, SwordWindup> WINDUP_CANDIDATES = new HashMap<>();
    private static final Map<UUID, Long> SWORD_WINDUPS = new HashMap<>();
    public static final int SWORD_WINDUP_START = -1, SWORD_WINDUP_END = -2;

    private static final class Punch {
        final ServerPlayer player; final long token; final boolean blackFlash;
        boolean strongSent, cameraSent;
        Punch(ServerPlayer player,long token,boolean blackFlash){this.player=player;this.token=token;this.blackFlash=blackFlash;}
    }
    private static final ThreadLocal<Deque<Punch>> PUNCHES=ThreadLocal.withInitial(ArrayDeque::new);
    private static Vec3 contact(Entity target,Entity source){
        Vec3 toward=source.position().subtract(target.position());toward=new Vec3(toward.x,0,toward.z).normalize();
        return target.position().add(0,target.getBbHeight()*.55,0).add(toward.scale(target.getBbWidth()*.5+.045));
    }
    private static FxPayload packet(Entity e,int action,long token,int a,int b,int c,float scale,Vec3 at,float yaw,float pitch){
        return new FxPayload(++sequence,token,action,e.getId(),e.getUUID(),e.level().dimension().location(),at.x,at.y,at.z,yaw,pitch,a,b,c,scale);
    }
    private static void send(Entity e,FxPayload payload){
        if(e.level().isClientSide||!e.getServer().isSameThread())return;
        for(ServerPlayer player:e.getServer().getPlayerList().getPlayers()){
            if(player.level()==e.level()&&player.distanceToSqr(payload.x(),payload.y(),payload.z())<=96*96&&player.connection.hasChannel(FxPayload.TYPE))PacketDistributor.sendToPlayer(player,payload);
        }
    }
    private static void state(Entity entity,int action,long token,int a,int b,int c,float scale){
        state(entity,action,token,a,b,c,scale,entity.getYRot());
    }
    private static void state(Entity entity,int action,long token,int a,int b,int c,float scale,float yaw){
        long now=entity.level().getGameTime();String signature=now+":"+token+":"+a+":"+b+":"+c;
        Key key=new Key(entity.getUUID(),action);if(signature.equals(DEDUP.put(key,signature)))return;
        // Bound metadata even on a long-running server with many ephemeral frozen entities.
        if(DEDUP.size()>8192)DEDUP.clear();
        Origin origin=action==FxPayload.PARRY&&b==ParryStatePayload.TIME_STOP?ORIGINS.get(entity.getUUID()):null;
        send(entity,packet(entity,action,token,a,b,c,origin==null?scale:origin.radius,origin==null?entity.position():origin.center,yaw,0));
    }
    public static void outbound(ServerPlayer recipient,Packet<?> packet){
        if(!recipient.server.isSameThread()||!(packet instanceof ClientboundCustomPayloadPacket custom))return;
        var data=custom.payload();
        if (data instanceof ChargeStatePayload p) {
            observeCharge(recipient, p);
        } else if (data instanceof AttackWindupStatePayload p) {
            if (p.phase() == AttackWindupStatePayload.CANCELABLE) {
                SwordWindup pending = WINDUP_CANDIDATES.remove(recipient.getUUID());
                if (pending != null && pending.tick() == recipient.level().getGameTime()) {
                    // An inactive sword press followed by the existing windup is a release candidate.
                    // Charge kind NONE is already ignored by older viewers at this point.
                    SWORD_WINDUPS.put(recipient.getUUID(), pending.token());
                    state(recipient, FxPayload.CHARGE, pending.token(), ChargeKind.NONE.ordinal(), SWORD_WINDUP_START, 0, 1);
                }
            } else if (p.phase() == AttackWindupStatePayload.IDLE) {
                Long token = SWORD_WINDUPS.remove(recipient.getUUID());
                if (token != null) {
                    state(recipient, FxPayload.CHARGE, token, ChargeKind.NONE.ordinal(), SWORD_WINDUP_END, 0, 1);
                }
            }
        } else if(data instanceof ParryStatePayload p)state(recipient,FxPayload.PARRY,p.token(),p.state(),p.outcome(),p.remainingTicks(),CombatConfig.TIME_STOP_RADIUS.get().floatValue());
        else if(data instanceof SlashStatePayload p&&p.remainingTicks()>0)state(recipient,FxPayload.SLASH,p.token(),p.remainingTicks(),(int)p.maximumDegrees(),0,CombatConfig.SLASH_DEPTH.get().floatValue(),p.yaw());
        else if(data instanceof FreezeStatePayload p){Entity e=recipient.serverLevel().getEntity(p.entityId());if(e!=null&&e.getUUID().equals(p.entityUuid()))state(e,FxPayload.FREEZE,0,p.frozen()?1:0,0,0,1);}
        else if(data instanceof StunStatePayload p){Entity e=recipient.serverLevel().getEntity(p.entityId());if(e!=null&&e.getUUID().equals(p.entityUuid()))state(e,FxPayload.STUN,0,p.remainingTicks(),p.held()?1:0,0,1);}
        else if (data instanceof DimensionCutStatePayload cut && cut.stage() == DimensionCutStatePayload.CUT_START
                && cut.branch() == DimensionCutStatePayload.PERFECT && cut.ownerUuid().equals(recipient.getUUID())) {
            sendDimensionCutEasterEgg(recipient, cut);
        }
    }

    private static void observeCharge(ServerPlayer player, ChargeStatePayload p) {
        UUID id = player.getUUID();
        int ticks = p.ticks(), required = p.requiredTicks();
        long now = player.level().getGameTime();
        WINDUP_CANDIDATES.remove(id);
        if (p.kind() == ChargeKind.SWORD.ordinal()) {
            SWORD_CHARGES.put(id, new SwordCharge(p.token(), ticks, required, now));
        } else {
            SwordCharge previous = SWORD_CHARGES.remove(id);
            if (p.kind() == ChargeKind.NONE.ordinal() && previous != null && previous.token() == p.token()) {
                // Regular charge snapshots are sent every four ticks. A near-full inactive press
                // may have just reached the threshold. Only an actual SLASH may start the strike.
                ticks = previous.ticks() + (int) Math.clamp(now - previous.observedAt(), 0L, 4L);
                required = previous.required();
                if (required > 0 && ticks >= required) WINDUP_CANDIDATES.put(id, new SwordWindup(p.token(), now));
            }
        }
        state(player, FxPayload.CHARGE, p.token(), p.kind(), ticks, required, 1);
    }

    private static void sendDimensionCutEasterEgg(ServerPlayer caster, DimensionCutStatePayload cut) {
        var stop = TimeStopManager.snapshot(caster);
        if (stop == null || !stop.source().equals(cut.timeStopSource())) return;
        var key = new Key(caster.getUUID(), FxPayload.DIMENSION_CUT_EASTER_EGG);
        String instance = cut.instanceId().toString();
        if (instance.equals(DEDUP.put(key, instance)) || !selectsDimensionCutEasterEgg(cut.instanceId())) return;

        var cue = packet(caster, FxPayload.DIMENSION_CUT_EASTER_EGG, cut.token(), 0, 0, 0,
                (float) stop.radius(), stop.center(), 0, 0);
        double radiusSquared = stop.radius() * stop.radius();
        for (ServerPlayer listener : caster.serverLevel().players()) {
            if (listener.isAlive() && !listener.hasDisconnected() && listener.connection.hasChannel(FxPayload.TYPE)
                    && listener.position().distanceToSqr(stop.center()) <= radiusSquared) {
                PacketDistributor.sendToPlayer(listener, cue);
            }
        }
    }

    static boolean selectsDimensionCutEasterEgg(UUID instance) {
        long seed = instance.getMostSignificantBits() ^ instance.getLeastSignificantBits();
        return new SplittableRandom(seed).nextInt(5) == 0;
    }
    @SubscribeEvent(priority=net.neoforged.bus.api.EventPriority.LOWEST)
    public static void launched(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event){
        fireCue(event.getEntity(),event.getEntity().position(),false);
    }
    @SubscribeEvent
    public static void detonated(net.neoforged.neoforge.event.level.ExplosionEvent.Detonate event){
        var blast=event.getExplosion();
        Entity projectile=blast.getDirectSourceEntity();
        Vec3 point=blast.center();
        if(projectile!=null && projectile.getPersistentData().contains("combatprototype:heat_contact",10)){
            var surface=projectile.getPersistentData().getCompound("combatprototype:heat_contact");
            point=new Vec3(surface.getDouble("x"),surface.getDouble("y"),surface.getDouble("z"));
        }
        fireCue(projectile,point,true);
    }
    private static void fireCue(Entity entity,Vec3 at,boolean impact){
        if(entity instanceof net.minecraft.world.entity.projectile.LargeFireball ball
                && ball.getOwner() instanceof ServerPlayer owner && ball.getPersistentData().hasUUID("combatprototype:susanoo_fireball"))
            observe(()->send(owner,packet(owner,FxPayload.SUSANOO_FIRE,0,impact?1:0,0,0,1,at,0,0)));
    }
    public static void beginPunch(ServerPlayer player,boolean blackFlash,long token){PUNCHES.get().push(new Punch(player,token,blackFlash));}
    public static void endPunch(boolean completed){
        Deque<Punch> stack=PUNCHES.get();Punch punch=stack.poll();if(stack.isEmpty())PUNCHES.remove();
        if(completed&&punch!=null)send(punch.player,packet(punch.player,FxPayload.PUNCH_RELEASE,punch.token,1,0,0,1,punch.player.position(),CombatAim.yaw(punch.player),0));
    }
    @SubscribeEvent public static void damaged(LivingDamageEvent.Post event){
        Entity target=event.getEntity();if(target.level().isClientSide||event.getNewDamage()<=0)return;
        try{
            if(event.getSource().getDirectEntity() instanceof AbstractArrow arrow&&HomingArrows.isSpecial(arrow)&&arrow.getPersistentData().getCompound("CombatPrototypeHoming").getBoolean("Assigned")){
                send(target,packet(target,FxPayload.HIT,0,3,0,0,1,target.position().add(0,target.getBbHeight()*.55,0),arrow.getYRot(),0));
            }
            if (event.getSource().is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK)
                    && event.getSource().getDirectEntity() instanceof ServerPlayer attacker && !attacker.isAutoSpinAttack()) {
                var frame=dev.combatprototype.attack.OrdinaryMelee.current(attacker);
                boolean sword=frame!=null && frame.owns(target)
                        && dev.combatprototype.compatibility.WeaponClassifier.classify(attacker.getMainHandItem())==ChargeKind.SWORD;
                boolean axe=dev.combatprototype.defense.AxeDefense.isAxe(attacker.getMainHandItem());
                boolean jab=frame!=null && frame.owns(target) && attacker.getMainHandItem().isEmpty();
                boolean metal=target instanceof net.minecraft.world.entity.animal.IronGolem || event.getEntity().getArmorValue()>=10;
                if(sword || axe || jab)send(target,packet(target,FxPayload.HIT,0,jab?6:axe?5:4,0,metal?1:0,1,
                        contact(target,attacker),CombatAim.yaw(attacker),0));
            }
            if(!event.getSource().is(CombatDamageSources.WALL)){
                Punch p=PUNCHES.get().peek();
                if(p!=null&&event.getSource().getDirectEntity()==p.player){
                    int contactKind=p.blackFlash?(p.strongSent?2:1):0;
                    send(target,packet(target,FxPayload.HIT,p.token,1,contactKind,0,1,contact(target,p.player),CombatAim.yaw(p.player),0));
                    if(!p.strongSent && !p.cameraSent){
                        cue(p.player,target,ContactCue.Kind.CHARGED,contact(target,p.player),CombatAim.yaw(p.player),p.blackFlash); p.cameraSent=true;
                    }
                    p.strongSent|=p.blackFlash; // One strong audiovisual beat; other actually hit targets retain local contact.
                }
                if(p==null)PUNCHES.remove();
            }
        }catch(RuntimeException error){VisualsMod.LOG.warn("Presentation observation skipped; combat unchanged",error);}
    }
    public static void slashHit(Entity target,ServerPlayer source){send(target,packet(target,FxPayload.HIT,0,2,0,0,1,contact(target,source),SwordSlashHandler.visualYaw(source),0));}
    public static void blockBroken(ServerPlayer player,BlockPos pos){send(player,packet(player,FxPayload.BLOCK,0,0,0,0,1,Vec3.atCenterOf(pos),SwordSlashHandler.visualYaw(player),0));}
    /** Listeners only observe already resolved core events. Exceptions cannot unwind combat. */
    private static void observe(Runnable work){try{work.run();}catch(RuntimeException error){VisualsMod.LOG.warn("Expansion presentation skipped; combat unchanged",error);}}
    @SubscribeEvent public static void contactCue(ContactCue e) {
        observe(()->cue(e.actor,e.target,e.kind,e.point,e.yaw,e.enhanced));
    }
    private static void cue(ServerPlayer actor,Entity target,ContactCue.Kind kind,Vec3 at,float yaw,boolean enhanced){
        var fx=packet(actor,FxPayload.CONTACT,actor.level().getGameTime(),kind.ordinal(),enhanced?1:0,0,1,at,yaw,0);
        send(actor,target==null?fx:fx.withTarget(target.getId(),target.getUUID()));
    }
    @SubscribeEvent public static void jab(dev.combatprototype.defense.PhaseJabEvent e){
        observe(()->send(e.player,packet(e.player,FxPayload.PHASE_JAB,0,e.stage.ordinal(),0,0,1,e.position,e.yaw,0)));
    }
    @SubscribeEvent public static void grab(TimeStopGrabEvent e){observe(()->send(e.player(),packet(e.player(),FxPayload.GRAB,e.token(),e.stage().ordinal(),e.hitIndex(),e.stage()==TimeStopGrabEvent.Stage.WINDUP?e.windupTicks():e.healthLoss()>0?1:0,1,e.target().position(),e.player().getYRot(),0).withTarget(e.target().getId(),e.target().getUUID())));}
    @SubscribeEvent public static void ranks(BreakRanksEvent e){observe(()->send(e.player(),packet(e.player(),FxPayload.BREAK_RANKS,0,e.affected().size(),0,0,1,e.center(),e.player().getYRot(),0).withTarget(e.primary().getId(),e.primary().getUUID())));}
    @SubscribeEvent public static void reward(ManualPunchResolvedEvent e){if(e.blackFlash()&&e.rewarded())observe(()->send(e.player(),packet(e.player(),FxPayload.REWARD,e.token(),e.effectiveTargets(),dev.combatprototype.config.TrialProfiles.singleBlackFollowup()?120:0,0,1,e.player().position(),e.player().getYRot(),0)));}
    @SubscribeEvent public static void spent(dev.combatprototype.attack.BlackFollowupSpent e){observe(()->
        send(e.player,packet(e.player,FxPayload.FOLLOWUP_SPENT,0,0,0,0,1,e.position.add(0,.8,0),e.player.getYRot(),0)));}
    @SubscribeEvent public static void boneImpact(dev.combatprototype.defense.SusanooWallEvent e){observe(()->{
        Vec3 from=e.target.getBoundingBox().getCenter(),dir=e.direction.multiply(1,0,1).normalize();
        var hit=e.target.level().clip(new ClipContext(from,from.add(dir.scale(e.target.getBbWidth()+1.1)),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,e.target));
        if(hit.getType()!=HitResult.Type.BLOCK)return;
        var at=hit.getLocation().add(Vec3.atLowerCornerOf(hit.getDirection().getNormal()).scale(.03));
        send(e.target,packet(e.target,FxPayload.SUSANOO_WALL,e.index,0,0,0,1,at,(float)Math.toDegrees(Math.atan2(-dir.x,dir.z)),0));
    });}
    @SubscribeEvent public static void dodge(MicroDodgeEvent e){observe(()->{
        Vec3 delta=e.to.subtract(e.from);double yaw=Math.toDegrees(Math.atan2(-delta.x,delta.z));
        int direction=Math.floorMod((int)Math.round((yaw-e.player.getYRot())/45),8);
        send(e.player,packet(e.player,FxPayload.MICRO,e.token,direction,e.protectionTicks,e.crossedTarget?1:0,(float)delta.horizontalDistance(),e.from,e.player.getYRot(),(float)yaw));
    });}
    @SubscribeEvent public static void lock(CrossbowLockEvent e){observe(()->{
        var owner=e.player();
        var message=packet(owner,FxPayload.LOCK,e.token(),e.stage().ordinal(),e.slot(),e.limit(),1,owner.position(),owner.getYRot(),0);
        if(e.stage()==CrossbowLockEvent.Stage.LOCK || e.stage()==CrossbowLockEvent.Stage.RESTORE){
            int slot=e.slot();
            if(slot<0 || slot>=e.targets().size())return;
            Entity target=owner.serverLevel().getEntity(e.targets().get(slot));
            if(target==null)return;
            message=message.withTarget(target.getId(),target.getUUID());
        }
        if(e.stage()==CrossbowLockEvent.Stage.SEARCH || e.stage()==CrossbowLockEvent.Stage.RELEASE || e.stage()==CrossbowLockEvent.Stage.CANCEL){
            send(owner,message);
        }else if(owner.connection.hasChannel(FxPayload.TYPE)){
            PacketDistributor.sendToPlayer(owner,message);
        }
    });}
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void arrow(EntityTickEvent.Post e){
        if(!(e.getEntity() instanceof AbstractArrow arrow)||arrow.level().isClientSide||!HomingArrows.isSpecial(arrow))return;
        observe(()->{
            if(HomingArrows.isGuided(arrow)){
                GUIDED.add(arrow.getUUID());if(arrow.tickCount%2==0)send(arrow,packet(arrow,FxPayload.ARROW,0,1,0,0,1,arrow.position(),arrow.getYRot(),arrow.getXRot()));
            }else if(GUIDED.remove(arrow.getUUID()))send(arrow,packet(arrow,FxPayload.ARROW,0,0,0,0,1,arrow.position(),arrow.getYRot(),arrow.getXRot()));
            if(GUIDED.size()>8192)GUIDED.clear();
        });
    }
    @SubscribeEvent
    public static void leave(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        SWORD_CHARGES.remove(id);
        WINDUP_CANDIDATES.remove(id);
        SWORD_WINDUPS.remove(id);
    }

    @SubscribeEvent public static void stopped(ServerStoppedEvent event){
        DEDUP.clear();ORIGINS.clear();GUIDED.clear();PUNCHES.remove();sequence=0;
        SWORD_CHARGES.clear();
        WINDUP_CANDIDATES.clear();
        SWORD_WINDUPS.clear();
    }
    private VisualServer(){}
}
