package dev.combatprototype.finisher;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.aim.CombatFacing;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.SpareDamage;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.PveDamage;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.input.DerivedActions;
import dev.combatprototype.input.DerivedTap;
import dev.combatprototype.network.FinisherInputPayload;
import dev.combatprototype.network.FinisherStatePayload;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** One-target summon timeline. The only health call is the exact final scoped normal hurt. */
@EventBusSubscriber(modid=CombatMod.ID)
public final class FinisherManager {
    private static final UUID ZERO=new UUID(0,0);
    private static final Map<UUID,Session> ACTIVE=new HashMap<>();
    private static final Map<UUID,DerivedTap> PENDING=new HashMap<>();
    private static final Map<UUID,Long> LAST=new HashMap<>();
    private static final Map<UUID,UUID> USED=new HashMap<>();
    private static final ThreadLocal<Scope> PERMIT=new ThreadLocal<>();
    private static final ThreadLocal<ServerPlayer> INTERNAL_MOVE=new ThreadLocal<>();
    public static Predicate<Entity> clientActive=ignored->false;
    private record Defense(UUID source,boolean stop,int remaining,TimeStopManager.Snapshot area){}
    private static final class Scope {
        final ServerPlayer player;final Entity struck;final LivingEntity core;final DamageSource damage;
        boolean attack=true;
        Scope(ServerPlayer p,Entity struck,LivingEntity core,DamageSource damage){player=p;this.struck=struck;this.core=core;this.damage=damage;}
    }
    private static final class Session {
        final ServerPlayer player;final Entity struck;final LivingEntity core;
        final UUID targetId,coreId,source;final ResourceKey<Level> dimension;
        final long token,started,sourceExpiry;final boolean stop;
        final int duration,travelTicks,actions;final float panel,damage;
        final ItemStack sword;final FinisherPathPlanner.Path path;
        final StunManager.ControlLease stun;
        int action,sequence;boolean resolved,appeared,travelEnded;
        Vec3 last;
        Session(ServerPlayer p,CombatTargets.Target target,Defense defense,long token,FinisherPathPlanner.Path path,double panel,StunManager.ControlLease stun){
            player=p;struck=target.struck();core=target.core();targetId=struck.getUUID();coreId=core.getUUID();source=defense.source;stop=defense.stop;
            dimension=p.level().dimension();this.token=token;started=ParryManager.clock(p);sourceExpiry=started+defense.remaining;
            duration=CombatConfig.FINISHER_TICKS.get();travelTicks=Math.min(CombatConfig.FINISHER_TRAVEL_TICKS.get(),duration-1);
            actions=FinisherTimeline.actions(stop);
            this.panel=(float)panel;damage=(float)(actions*panel);sword=p.getMainHandItem().copy();this.path=path;this.stun=stun;last=p.position();
        }
    }
    private static Defense defense(ServerPlayer p){
        var stop=TimeStopManager.snapshot(p);if(stop!=null)return new Defense(stop.source(),true,stop.remainingTicks(),stop);
        var phase=EvasiveEffects.snapshot(p);return phase!=null&&phase.outcome()==ParryOutcome.PHASE?new Defense(phase.source(),false,phase.remainingTicks(),null):null;
    }
    public static boolean isActorActive(Entity e){return e.level().isClientSide?clientActive.test(e):ACTIVE.containsKey(e.getUUID())&&ACTIVE.get(e.getUUID()).player==e;}
    public static boolean isTravelling(ServerPlayer p){var s=ACTIVE.get(p.getUUID());return s!=null&&s.player==p&&!s.travelEnded;}
    public static boolean isInternalMovement(Entity e){return INTERNAL_MOVE.get()==e;}
    public static boolean consumeAttackPermit(Entity actor,Entity struck){
        Scope s=PERMIT.get();if(s==null||s.player!=actor||s.struck!=struck||!s.attack||StunManager.isStunned(s.player)||EntityFreezeManager.isFrozen(s.player))return false;
        s.attack=false;return true;
    }
    public static boolean permitsDamage(DamageSource source,Entity target){
        Scope s=PERMIT.get();var active=s==null?null:ACTIVE.get(s.player.getUUID());
        return s!=null&&s.damage==source&&s.damage!=null&&active!=null&&active.resolved&&active.core==s.core&&(target==s.core||target==s.struck);
    }
    public static void handle(ServerPlayer p,FinisherInputPayload input){
        handle(p, input, System.nanoTime());
    }
    public static void handle(ServerPlayer p, FinisherInputPayload input, long receivedNanos){
        if(input.sequence()<=0||input.clientTick()<0||input.action()<0||input.action()>FinisherInputPayload.RELEASE)return;
        long last=LAST.getOrDefault(p.getUUID(),0L);
        DerivedTap previous=PENDING.get(p.getUUID());
        if(input.action()==FinisherInputPayload.RELEASE){
            if(previous!=null)previous.release(p,input.sequence());
            return;
        }
        if(input.action()==FinisherInputPayload.CANCEL){
            if(input.sequence()!=last)return;PENDING.remove(p.getUUID());Session s=ACTIVE.get(p.getUUID());if(s!=null&&s.token==input.sequence())end(s,false,"client_cancel");return;
        }
        if(input.sequence()<=last)return;LAST.put(p.getUUID(),input.sequence());
        Defense d=defense(p);
        if(!canBegin(p,d)||DerivedActions.preparing(p)){reject(p,input.sequence(),"ineligible_or_already_used");return;}
        boolean same=previous!=null&&previous.matches(p,d.source);
        if(same&&!previous.released()){feedback(p,input.sequence(),"release_required");return;}
        PENDING.remove(p.getUUID());
        if(!same||!previous.inWindow(receivedNanos)){
            PENDING.put(p.getUUID(),new DerivedTap(p,d.source,input.sequence(),receivedNanos));
            feedback(p,input.sequence(),"first_press_recorded");return;
        }
        if(!start(p,d,input.sequence(),previous))reject(p,input.sequence(),"target_path_or_duration_rejected");
    }
    private static boolean canBegin(ServerPlayer p, Defense d) {
        return d != null && p.isAlive() && !p.isRemoved() && !p.isSpectator() && p.containerMenu == p.inventoryMenu
                && !StunManager.isStunned(p) && !EntityFreezeManager.isFrozen(p) && !CombatStatus.hasActionSession(p)
                && !AttackWindup.committed(p)
                && WeaponClassifier.classify(p.getMainHandItem()) == ChargeKind.SWORD && !d.source.equals(USED.get(p.getUUID()));
    }
    private static boolean start(ServerPlayer p,Defense d,long token,DerivedTap first){
        if(d.stop&&d.remaining<CombatConfig.FINISHER_TICKS.get()+CombatConfig.TIME_STOP_ATTACK_END_TICKS.get())return false;
        if(!DerivedActions.reserve(p))return false;
        try{
            CombatTargets.Target target=select(p);if(target==null)return false;
            Scope old=PERMIT.get();PERMIT.set(new Scope(p,target.struck(),target.core(),null));boolean allowed;
            try{allowed=CommonHooks.onPlayerAttackTarget(p,target.struck());}finally{if(old==null)PERMIT.remove();else PERMIT.set(old);}
            Defense current=defense(p);
            if(!allowed||!canBegin(p,current)||!first.matches(p,current.source)||!CombatTargets.legal(p,target.struck(),target.core())
                    ||!ChargeControl.prepare(p))return false;
            var path=FinisherPathPlanner.plan(p,target.core(),d.area);if(path==null)return false;
            double panel=PveDamage.snapshot(p).sword();if(!Double.isFinite(panel)||panel<=0||!Float.isFinite((float)(8*panel)))return false;
            ChargeManager.cancel(p);SwordSlashHandler.cancel(p);p.stopUsingItem();
            StunManager.ControlLease stun=d.stop?null:StunManager.holdFor(target.core(),CombatConfig.FINISHER_STUN_TICKS.get());
            if(!d.stop&&stun==null)return false;
            var s=new Session(p,target,d,token,path,panel,stun);ACTIVE.put(p.getUUID(),s);USED.put(p.getUUID(),d.source);
            CombatFacing.begin(p, CombatAim.current(p), 9);
            ParryManager.derivedStarted(p, d.source, d.stop ? dev.combatprototype.defense.ParryCost.STOP_DANCE : dev.combatprototype.defense.ParryCost.PHASE_DANCE);
            emit(s,FinisherStatePayload.BEGIN,-1,0,"");emit(s,FinisherStatePayload.PASS_THROUGH,-1,0,"start");return true;
        }finally{DerivedActions.release(p);}
    }
    private static CombatTargets.Target select(ServerPlayer p){
        double range=CombatConfig.FINISHER_RANGE.get(),minimum=Math.cos(Math.toRadians(CombatConfig.FINISHER_ANGLE.get()));
        Vec3 eye=p.getEyePosition(),look=CombatAim.look(p);var targets=new ArrayList<CombatTargets.Target>();
        for(Entity struck:p.level().getEntities(p,p.getBoundingBox().inflate(range),e->!e.isRemoved())){
            var resolved=ForcedHealthDamage.resolve(struck);if(resolved==null||!CombatTargets.legal(p,struck,resolved.core()))continue;
            Vec3 delta=struck.getBoundingBox().getCenter().subtract(eye);
            if(delta.lengthSqr()>range*range||delta.normalize().dot(look)<minimum||!p.hasLineOfSight(struck))continue;
            targets.add(new CombatTargets.Target(struck,resolved.core()));
        }
        targets.sort(Comparator.<CombatTargets.Target>comparingDouble(t->-t.struck().getBoundingBox().getCenter().subtract(eye).normalize().dot(look))
                .thenComparingDouble(t->t.struck().distanceToSqr(p)));
        return targets.isEmpty()?null:targets.getFirst();
    }
    private static String invalid(Session s){
        ServerPlayer p=s.player;
        if(!p.isAlive()||p.isRemoved()||p.isSpectator()||p.isPassenger()||p.isSleeping()||p.containerMenu!=p.inventoryMenu||p.level().dimension()!=s.dimension||StunManager.isStunned(p)||EntityFreezeManager.isFrozen(p))return "actor_lifecycle_or_control";
        if(s.struck.isRemoved()||s.core.isRemoved()||!s.core.isAlive()||s.struck.level()!=p.level()||s.core.level()!=p.level()
                ||!s.struck.getUUID().equals(s.targetId)||!s.core.getUUID().equals(s.coreId)||!CombatTargets.legal(p,s.struck,s.core))return "target_lifecycle";
        Defense d=defense(p);long now=ParryManager.clock(p);
        if(s.stop)return d==null||!d.stop||!d.source.equals(s.source)?"time_stop_ended":null;
        if(d!=null&&!d.source.equals(s.source))return "defense_replaced";
        return d==null&&now<s.sourceExpiry?"phase_cancelled_early":null;
    }
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void tick(ServerTickEvent.Post e){
        for (var pending : new ArrayList<>(PENDING.values())) {
            Defense d=defense(pending.player);
            if (!canBegin(pending.player,d)||!pending.matches(pending.player,d.source))
                PENDING.remove(pending.player.getUUID(),pending);
        }
        for(Session s:new ArrayList<>(ACTIVE.values())){
            String failure=invalid(s);if(failure!=null){end(s,false,failure);continue;}
            long age=ParryManager.clock(s.player)-s.started;if(age<0){end(s,false,"clock_reversed");continue;}
            if(!s.travelEnded){
                Vec3 next=s.path.at(age/(double)s.travelTicks);
                if(!FinisherPathPlanner.segmentClear(s.player,s.player.position(),next)
                        ||dev.combatprototype.defense.SafeDodge.crossesBody(s.player,s.player.position(),next,s.core.getBoundingBox())){end(s,false,"path_obstructed");continue;}
                ServerPlayer outer=INTERNAL_MOVE.get();INTERNAL_MOVE.set(s.player);
                try{s.player.connection.teleport(next.x,next.y,next.z,s.player.getYRot(),s.player.getXRot());}
                finally{if(outer==null)INTERNAL_MOVE.remove();else INTERNAL_MOVE.set(outer);}
                s.last=next;
                if(age>=s.travelTicks){s.travelEnded=true;emit(s,FinisherStatePayload.PASS_THROUGH,-1,0,"arrived");}
            }
            if(ACTIVE.get(s.player.getUUID())!=s)continue;
            if(!s.appeared&&age>=s.travelTicks){s.appeared=true;emit(s,FinisherStatePayload.SWORDS_APPEAR,-1,0,"");}
            while(ACTIVE.get(s.player.getUUID())==s&&s.action<s.actions&&age>=FinisherTimeline.at(s.action,s.duration,s.actions)){
                int action=s.action++;
                emit(s,s.stop?(action%2==0?FinisherStatePayload.THRUST:FinisherStatePayload.SLASH):FinisherStatePayload.SLASH,
                        s.stop?action/2:action,0,"");
            }
            if(ACTIVE.get(s.player.getUUID())==s&&age>=s.duration&&!s.resolved)resolve(s);
        }
    }
    private static void resolve(Session s){
        s.resolved=true;DamageSource source=s.player.damageSources().playerAttack(s.player);
        Scope old=PERMIT.get();PERMIT.set(new Scope(s.player,s.struck,s.core,source));float before=s.core.getHealth(),absorption=s.core.getAbsorptionAmount();
        try{
            if(CommonHooks.onPlayerAttackTarget(s.player,s.struck)&&ACTIVE.get(s.player.getUUID())==s&&invalid(s)==null)
                SpareDamage.hurt(s.struck, s.core, source, s.damage, dev.combatprototype.defense.DerivedSkillInput.sneakHeld(s.player)
                        ? new SpareDamage.Origin(s.player, s.source, s.token, SpareDamage.Skill.FINISHER) : null);
        }finally{if(old==null)PERMIT.remove();else PERMIT.set(old);}
        if(ACTIVE.get(s.player.getUUID())!=s)return;
        if(s.stop&&(s.core.getHealth()<before||s.core.getAbsorptionAmount()<absorption))TimeStopManager.effectiveSummonAttack(s.player,s.struck,s.source);
        emit(s,FinisherStatePayload.DAMAGE,-1,Math.max(0,before-s.core.getHealth()),
                s.core.getAbsorptionAmount()<absorption ? "absorption_hit" : "");end(s,true,"completed");
    }
    private static FinisherStatePayload data(Session s,byte stage,int sword,float loss,String reason){
        return new FinisherStatePayload(s.player.getId(),s.player.getUUID(),s.struck.getId(),s.targetId,s.coreId,s.dimension.location(),s.token,s.started,s.duration,++s.sequence,
                stage,sword,s.stop,s.source,s.panel,s.damage,loss,stage==FinisherStatePayload.BEGIN?s.sword:ItemStack.EMPTY,
                stage==FinisherStatePayload.BEGIN?s.path.points():java.util.List.of(),reason);
    }
    private static void emit(Session s,byte stage,int sword,float loss,String reason){
        if(stage!=FinisherStatePayload.END&&stage!=FinisherStatePayload.CANCEL&&ACTIVE.get(s.player.getUUID())!=s)return;
        var payload=data(s,stage,sword,loss,reason);PacketDistributor.sendToPlayersTrackingEntityAndSelf(s.player,payload);NeoForge.EVENT_BUS.post(new FinisherTimelineEvent(s.player,payload));
    }
    private static void reject(ServerPlayer p,long token,String reason){
        PENDING.remove(p.getUUID());feedback(p,token,reason);
    }
    private static void feedback(ServerPlayer p,long token,String reason){
        PacketDistributor.sendToPlayer(p,new FinisherStatePayload(p.getId(),p.getUUID(),-1,ZERO,ZERO,p.level().dimension().location(),token,ParryManager.clock(p),0,0,
                FinisherStatePayload.REJECT,-1,false,ZERO,0,0,0,ItemStack.EMPTY,java.util.List.of(),reason));
    }
    private static void end(Session s,boolean complete,String reason){
        if(!ACTIVE.remove(s.player.getUUID(),s))return;
        if(!complete&&s.stun!=null)s.stun.close(); // Successful phase stun retains its own original 60-tick deadline.
        emit(s,complete?FinisherStatePayload.END:FinisherStatePayload.CANCEL,-1,0,reason);
    }
    public static void cancel(Entity entity,String reason){
        PENDING.remove(entity.getUUID());for(Session s:new ArrayList<>(ACTIVE.values()))if(s.player==entity||s.struck==entity||s.core==entity)end(s,false,reason);
    }
    public static void checkPendingEquipment(ServerPlayer player) {
        var pending = PENDING.get(player.getUUID());
        if (pending != null && !pending.equipmentMatches(player)) PENDING.remove(player.getUUID(), pending);
    }
    @SubscribeEvent public static void tracking(PlayerEvent.StartTracking e){
        if(e.getEntity() instanceof ServerPlayer observer){Session s=ACTIVE.get(e.getTarget().getUUID());if(s!=null&&s.player==e.getTarget())PacketDistributor.sendToPlayer(observer,data(s,FinisherStatePayload.BEGIN,-1,0,"tracking"));}
    }
    @SubscribeEvent public static void left(EntityLeaveLevelEvent e){cancel(e.getEntity(),"removed");}
    @SubscribeEvent public static void teleported(EntityTeleportEvent e){if(!isInternalMovement(e.getEntity()))cancel(e.getEntity(),"teleported");}
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void death(LivingDeathEvent e){
        if(e.isCanceled())return;
        Scope scope=PERMIT.get();Session s=scope==null?null:ACTIVE.get(scope.player.getUUID());
        if(s!=null&&s.resolved&&scope.damage==e.getSource()&&s.core==e.getEntity())return;
        cancel(e.getEntity(),"death");
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){cancel(e.getEntity(),"logout");LAST.remove(e.getEntity().getUUID());USED.remove(e.getEntity().getUUID());}
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){cancel(e.getEntity(),"dimension");}
    @SubscribeEvent public static void clone(PlayerEvent.Clone e){cancel(e.getOriginal(),"clone");}
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent e){cancel(e.getEntity(),"mode");}
    @SubscribeEvent public static void stopped(ServerStoppedEvent e){for(Session s:new ArrayList<>(ACTIVE.values()))end(s,false,"server_stopped");PENDING.clear();LAST.clear();USED.clear();PERMIT.remove();INTERNAL_MOVE.remove();}
    private FinisherManager(){}
}
