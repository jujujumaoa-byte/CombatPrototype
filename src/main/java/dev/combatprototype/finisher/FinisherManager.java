package dev.combatprototype.finisher;

import dev.combatprototype.CombatMod;
import dev.combatprototype.ability.Ability;
import dev.combatprototype.ability.AbilityRequest;
import dev.combatprototype.ability.AbilityTransaction;
import dev.combatprototype.ability.AbilityTransactions;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.aim.CombatFacing;
import dev.combatprototype.attack.AttackWindup;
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
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.DerivedPermission;
import dev.combatprototype.defense.GrabOwnership;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.input.DerivedActions;
import dev.combatprototype.input.DerivedTap;
import dev.combatprototype.network.FinisherInputPayload;
import dev.combatprototype.network.FinisherStatePayload;
import dev.combatprototype.network.CombatFacingPayload;
import dev.combatprototype.playerrage.PlayerRage;
import dev.combatprototype.playerrage.PlayerRageLedger.AttackKind;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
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
    private record Defense(UUID source,boolean stop,int remaining,TimeStopManager.Snapshot area) {
        boolean direct() { return source.equals(ZERO); }
        boolean worldStop() { return stop && !direct(); }
    }
    private static final class Scope {
        final ServerPlayer player;final Entity struck;final LivingEntity core;final DamageSource damage;
        final Session session;
        boolean attack=true;
        Scope(ServerPlayer p,Entity struck,LivingEntity core,DamageSource damage,Session session){player=p;this.struck=struck;this.core=core;this.damage=damage;this.session=session;}
    }
    private static final class Session {
        final ServerPlayer player;final Entity struck;final LivingEntity core;
        final UUID targetId,coreId,source;final ResourceKey<Level> dimension;
        final long token,started,sourceExpiry;final boolean stop,routedInput;
        final int duration,travelTicks,actions,slot;final float panel,damage;
        final ItemStack sword;final FinisherPathPlanner.Path path;
        final StunManager.ControlLease stun;
        final GrabOwnership targetOwner;
        final AbilityTransaction.Execution execution;
        final PlayerRage.Attack rage;
        CombatFacingPayload facing;
        int action,sequence;boolean resolved,settled,appeared,travelEnded;
        Vec3 last;
        Session(ServerPlayer p,CombatTargets.Target target,Defense defense,long token,FinisherPathPlanner.Path path,
                double panel,StunManager.ControlLease stun,GrabOwnership targetOwner,AbilityTransaction.Execution execution,
                boolean routedInput, PlayerRage.Attack rage){
            player=p;struck=target.struck();core=target.core();targetId=struck.getUUID();coreId=core.getUUID();source=defense.source;stop=defense.stop;
            dimension=p.level().dimension();this.token=token;started=ParryManager.clock(p);sourceExpiry=started+defense.remaining;
            duration=FinisherTimeline.duration(stop);travelTicks=FinisherTimeline.arrival(stop);
            actions=FinisherTimeline.actions(stop);
            this.panel=(float)panel;damage=(float)(actions*panel);sword=p.getMainHandItem().copy();this.path=path;this.stun=stun;
            this.targetOwner=targetOwner;this.execution=execution;this.routedInput=routedInput;
            this.rage = rage;
            last=p.position();slot=p.getInventory().selected;
        }
        boolean direct() { return source.equals(ZERO); }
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
        return s!=null&&s.damage==source&&s.damage!=null&&active!=null&&active==s.session&&active.resolved&&(target==s.core||target==s.struck);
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
            if(input.sequence()!=last)return;
            PENDING.remove(p.getUUID());
            Session s=ACTIVE.get(p.getUUID());
            if(s!=null&&s.player==p&&s.token==input.sequence()&&!s.routedInput&&(s.stop||s.execution==null))end(s,false,"client_cancel");
            return;
        }
        if(input.sequence()<=last)return;LAST.put(p.getUUID(),input.sequence());
        Defense d=defense(p);
        if(!canBegin(p,d)||!legacyInput(p,d)||DerivedActions.preparing(p)){reject(p,input.sequence(),"ineligible_or_already_used");return;}
        boolean same=previous!=null&&previous.matches(p,d.source);
        if(same&&!previous.released()){feedback(p,input.sequence(),"release_required");return;}
        PENDING.remove(p.getUUID());
        if(!same||!previous.inWindow(receivedNanos)){
            PENDING.put(p.getUUID(),new DerivedTap(p,d.source,input.sequence(),receivedNanos));
            feedback(p,input.sequence(),"first_press_recorded");return;
        }
        if(!startReserved(p,d,input.sequence(),previous))reject(p,input.sequence(),"target_path_or_duration_rejected");
    }
    private static boolean legacyInput(ServerPlayer p, Defense d) {
        return d.stop || !BuiltinDefenseEffects.isLivePlayer(p) && !EvasiveEffects.isPerfectPhased(p);
    }

    private static boolean canBegin(ServerPlayer p, Defense d) {
        return d != null && p.isAlive() && !p.isRemoved() && !p.isSpectator() && p.containerMenu == p.inventoryMenu
                && !StunManager.isStunned(p) && !EntityFreezeManager.isFrozen(p) && !CombatStatus.hasActionSession(p)
                && !CombatStatus.isOrdinaryPhased(p)
                && !AttackWindup.committed(p)
                && WeaponClassifier.classify(p.getMainHandItem()) == ChargeKind.SWORD
                && (d.direct() ? ChargeControl.validPosture(p) && !EvasiveEffects.isPhased(p) && defense(p) == null
                    : !d.source.equals(USED.get(p.getUUID())));
    }

    /** Server executor for a confirmed direct sword dance input. */
    public static boolean startDirect(ServerPlayer player, boolean large, long token) {
        var direct = new Defense(ZERO, large, 1, null);
        return token > 0 && canBegin(player, direct)
                && (large || ServerRating.snapshot(player).effectiveRank().permits(Ability.SMALL_SWORD_DANCE.permission()))
                && startReserved(player, direct, token, null);
    }

    public static boolean startFromPhase(ServerPlayer player, UUID source, long token) {
        return startFromState(player, source, false, token, null);
    }

    /** The state input dispatcher holds the reservation and supplies the locked first tap. */
    public static boolean startFromState(ServerPlayer player, UUID source, boolean large, long token, DerivedTap first) {
        var state = defense(player);
        if (token <= 0 || !DerivedActions.preparing(player) || !canBegin(player, state) || state.stop != large
                || !state.source.equals(source) || first != null && !first.matches(player, source)) return false;
        var parent = large ? TimeStopManager.execution(player, source) : EvasiveEffects.phaseExecution(player, source);
        return parent != null && start(player, state, token, first, true);
    }

    public static void cancelRoutedInputThrough(ServerPlayer player, long boundary) {
        var session = ACTIVE.get(player.getUUID());
        if (session != null && session.player == player && session.routedInput && session.execution != null
                && session.token <= boundary) end(session, false, "client_cancel");
    }

    private static boolean startReserved(ServerPlayer p, Defense d, long token, DerivedTap first) {
        if (!DerivedActions.reserve(p)) return false;
        try { return start(p, d, token, first, d.direct()); }
        finally { DerivedActions.release(p); }
    }

    private static boolean start(ServerPlayer p,Defense d,long token,DerivedTap first,boolean routedInput){
        if(d.remaining<=0)return false;
        AbilityTransaction.Execution execution = null;
        StunManager.ControlLease stun = null;
        GrabOwnership targetOwner = null;
        Session session = null;
        try{
            CombatTargets.Target target=select(p);if(target==null)return false;
            boolean directLarge=d.direct()&&d.stop;
            var directHand=d.direct()?new DerivedTap(p,d.source,token,0):null;
            var actorStart=p.position();var targetStart=target.struck().position();var coreStart=target.core().position();
            Scope old=PERMIT.get();PERMIT.set(new Scope(p,target.struck(),target.core(),null,null));boolean allowed;
            try{allowed=CommonHooks.onPlayerAttackTarget(p,target.struck());}finally{if(old==null)PERMIT.remove();else PERMIT.set(old);}
            Defense current=d.direct()?d:defense(p);
            if(!allowed||!canBegin(p,current)||!d.source.equals(current.source)||first!=null&&!first.matches(p,current.source)
                    ||directHand!=null&&!directHand.equipmentMatches(p)
                    ||!CombatTargets.legal(p,target.struck(),target.core())
                    ||!d.worldStop()&&(d.direct()||EvasiveEffects.isPerfectPhased(p))
                        &&!DerivedPermission.permitsControl(target,p.damageSources().playerAttack(p))
                    ||!ChargeControl.prepare(p))return false;
            if(directLarge){
                if(!directTarget(p,target)||!p.position().equals(actorStart)||!target.struck().position().equals(targetStart)
                        ||!target.core().position().equals(coreStart))return false;
                targetOwner=GrabOwnership.acquire(target.core());
                if(targetOwner==null)return false;
            }
            var path=FinisherPathPlanner.plan(p,target.core(),d.area);if(path==null)return false;
            double panel=PveDamage.snapshot(p).sword();if(!Double.isFinite(panel)||panel<=0||!Float.isFinite((float)(8*panel)))return false;
            var parent=d.stop?TimeStopManager.execution(p,d.source):EvasiveEffects.phaseExecution(p,d.source);
            if(routedInput||parent!=null||EvasiveEffects.isPerfectPhased(p)||BuiltinDefenseEffects.isLivePlayer(p)){
                if(!d.direct()&&parent==null)return false;
                Ability ability=d.stop?Ability.LARGE_SWORD_DANCE:Ability.SMALL_SWORD_DANCE;
                execution=AbilityTransactions.commit(d.direct()
                        ?AbilityRequest.direct(p,ability,true):AbilityRequest.derived(p,ability,parent,true));
                if(execution==null)return false;
            }
            if(!d.worldStop())AttackWindup.cancelForDerived(p);
            ChargeManager.cancel(p);SwordSlashHandler.cancel(p);p.stopUsingItem();
            if(directLarge&&(!canBegin(p,d)||!directHand.equipmentMatches(p)||!directTarget(p,target)))return false;
            stun=d.worldStop()?null:directLarge?StunManager.hold(target.core())
                    :StunManager.holdFor(target.core(),CombatConfig.FINISHER_STUN_TICKS.get());
            if(!d.worldStop()&&stun==null)return false;
            if(execution!=null&&!AbilityTransactions.ownsExecution(p,execution,execution.ability()))return false;
            if(directLarge&&(!canBegin(p,d)||!directHand.equipmentMatches(p)||!directTarget(p,target)
                    ||!p.position().equals(actorStart)||!target.struck().position().equals(targetStart)||!target.core().position().equals(coreStart)
                    ||!StunManager.hasControlLease(target.core())))return false;
            if(stun!=null)AbilityTransactions.benefit(execution);
            var rage = PlayerRage.commit(p, d.direct() ? AttackKind.ADVANCED : null, List.of(target));
            var s=new Session(p,target,d,token,path,panel,stun,targetOwner,execution,routedInput,rage);
            session=s;
            ACTIVE.put(p.getUUID(),s);
            AbilityTransactions.onAbort(execution,()->end(s,false,"transaction_abort"));
            if(execution==null)USED.put(p.getUUID(),d.source);
            s.facing=CombatFacing.begin(p, CombatAim.current(p), 9);
            if(execution==null)
                ParryManager.derivedStarted(p,d.source,d.stop?dev.combatprototype.defense.ParryCost.STOP_DANCE:dev.combatprototype.defense.ParryCost.PHASE_DANCE);
            emit(s,FinisherStatePayload.BEGIN,-1,0,"");emit(s,FinisherStatePayload.PASS_THROUGH,-1,0,"start");return true;
        }catch(RuntimeException | Error error){
            AbilityTransactions.fail(execution,error);
            if(session!=null)end(session,false,"exception");
            throw error;
        }finally{
            if(session==null){
                try{if(stun!=null)stun.close();}
                finally{try{if(targetOwner!=null)targetOwner.close();}finally{AbilityTransactions.fail(execution);}}
            }
        }
    }
    private static boolean directTarget(ServerPlayer player,CombatTargets.Target target){
        return CombatTargets.legal(player,target.struck(),target.core()) && !EntityFreezeManager.isFrozen(target.core())
                && !CombatStatus.hasActionSession(target.core());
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
        if(s.execution!=null&&!AbilityTransactions.ownsExecution(p,s.execution,s.execution.ability()))return "execution_replaced";
        if(s.settled)return null;
        if((!s.stop||s.direct())&&s.execution!=null&&(p.getInventory().selected!=s.slot||!ItemStack.matches(s.sword,p.getMainHandItem())))return "equipment_changed";
        if(s.struck.isRemoved()||s.core.isRemoved()||!s.core.isAlive()||s.struck.level()!=p.level()||s.core.level()!=p.level()
                ||!s.struck.getUUID().equals(s.targetId)||!s.core.getUUID().equals(s.coreId)||!CombatTargets.legal(p,s.struck,s.core))return "target_lifecycle";
        if(s.direct())return s.stop&&(EntityFreezeManager.isFrozen(s.core)||!StunManager.hasControlLease(s.core))?"target_control_lost":null;
        Defense d=defense(p);long now=ParryManager.clock(p);
        if(s.stop)return TimeStopManager.isDanceSource(p,s.source) ? null : "time_stop_ended";
        if(d!=null&&!d.source.equals(s.source))return "defense_replaced";
        return d==null&&now<s.sourceExpiry?"phase_cancelled_early":null;
    }
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void tick(ServerTickEvent.Post e){
        for (var pending : new ArrayList<>(PENDING.values())) {
            Defense d=defense(pending.player);
            if (!canBegin(pending.player,d)||!legacyInput(pending.player,d)||!pending.matches(pending.player,d.source))
                PENDING.remove(pending.player.getUUID(),pending);
        }
        for(Session s:new ArrayList<>(ACTIVE.values())){
            try {
            if(ACTIVE.get(s.player.getUUID())!=s)continue;
            String failure=invalid(s);if(failure!=null){end(s,false,failure);continue;}
            if(ACTIVE.get(s.player.getUUID())!=s)continue;
            long age=ParryManager.clock(s.player)-s.started;if(age<0){end(s,false,"clock_reversed");continue;}
            if(!s.travelEnded){
                Vec3 next=s.path.at(age/(double)s.travelTicks);
                if(!FinisherPathPlanner.segmentClear(s.player,s.player.position(),next)
                        ||dev.combatprototype.defense.SafeDodge.crossesBody(s.player,s.player.position(),next,s.core.getBoundingBox())){end(s,false,"path_obstructed");continue;}
                ServerPlayer outer=INTERNAL_MOVE.get();INTERNAL_MOVE.set(s.player);
                Vec3 previousPosition=s.player.position();
                try{
                    float yaw=s.player.getYRot();
                    if(s.stop && age>=s.travelTicks){
                        Vec3 travel=next.subtract(s.path.points().getFirst());
                        yaw=(float)Math.toDegrees(Math.atan2(-travel.x,travel.z))+32f;
                        s.player.setYBodyRot(yaw);
                        s.player.setYHeadRot(yaw);
                    }
                    s.player.connection.teleport(next.x,next.y,next.z,yaw,s.player.getXRot());
                }
                finally{
                    if(outer==null)INTERNAL_MOVE.remove();else INTERNAL_MOVE.set(outer);
                    if(!s.player.position().equals(previousPosition))AbilityTransactions.benefit(s.execution);
                }
                s.last=next;
                s.player.setDeltaMovement(Vec3.ZERO);
                if(age>=s.travelTicks){s.travelEnded=true;emit(s,FinisherStatePayload.PASS_THROUGH,-1,0,"arrived");}
            }
            if(s.travelEnded){
                if(s.stop && s.player.position().distanceToSqr(s.last)>0.0004){
                    if(!FinisherPathPlanner.segmentClear(s.player,s.player.position(),s.last)){end(s,false,"stance_obstructed");continue;}
                    ServerPlayer previous=INTERNAL_MOVE.get();
                    INTERNAL_MOVE.set(s.player);
                    try{s.player.connection.teleport(s.last.x,s.last.y,s.last.z,s.player.getYRot(),s.player.getXRot());}
                    finally{if(previous==null)INTERNAL_MOVE.remove();else INTERNAL_MOVE.set(previous);}
                }
                var velocity=s.player.getDeltaMovement();
                if(velocity.horizontalDistanceSqr()>1.0e-7)s.player.setDeltaMovement(0,velocity.y,0);
            }
            if(ACTIVE.get(s.player.getUUID())!=s)continue;
            if(!s.appeared&&age>=s.travelTicks){s.appeared=true;emit(s,FinisherStatePayload.SWORDS_APPEAR,-1,0,"");}
            while(ACTIVE.get(s.player.getUUID())==s&&s.action<s.actions&&age>=FinisherTimeline.at(s.action,s.duration,s.actions,s.travelTicks)){
                int action=s.action++;
                emit(s,s.stop?(action%2==0?FinisherStatePayload.THRUST:FinisherStatePayload.SLASH):FinisherStatePayload.SLASH,
                        s.stop?action/2:action,0,"");
            }
            if(ACTIVE.get(s.player.getUUID())==s&&!s.resolved&&age>=FinisherTimeline.settlement(s.stop))resolve(s);
            if(ACTIVE.get(s.player.getUUID())==s&&s.settled&&age>=s.duration)end(s,true,"completed");
            } catch (RuntimeException error) {
                AbilityTransactions.fail(s.execution,error);
                end(s,false,"exception");
            }
        }
    }
    private static void resolve(Session s){
        s.resolved=true;DamageSource source=s.player.damageSources().playerAttack(s.player);
        var actorPosition=s.player.position();var targetPosition=s.struck.position();var corePosition=s.core.position();
        Scope old=PERMIT.get();PERMIT.set(new Scope(s.player,s.struck,s.core,source,s));float before=s.core.getHealth(),absorption=s.core.getAbsorptionAmount();
        try{
            if(CommonHooks.onPlayerAttackTarget(s.player,s.struck)&&invalid(s)==null&&ACTIVE.get(s.player.getUUID())==s
                    &&(s.execution==null||s.player.position().equals(actorPosition)&&s.struck.position().equals(targetPosition)
                        &&s.core.position().equals(corePosition))) {
                try (var contact = s.rage.contact(new CombatTargets.Target(s.struck, s.core), source)) {
                    SpareDamage.hurt(s.struck, s.core, source, s.damage, dev.combatprototype.defense.DerivedSkillInput.sneakHeld(s.player)
                            ? new SpareDamage.Origin(s.player, s.source, s.token, SpareDamage.Skill.FINISHER) : null);
                }
            } else s.rage.reject();
        }finally{
            if(old==null)PERMIT.remove();else PERMIT.set(old);
            if(s.core.getHealth()<before||s.core.getAbsorptionAmount()<absorption)AbilityTransactions.benefit(s.execution);
        }
        if(ACTIVE.get(s.player.getUUID())!=s)return;
        s.settled=true;
        emit(s,FinisherStatePayload.DAMAGE,-1,Math.max(0,before-s.core.getHealth()),
                s.core.getAbsorptionAmount()<absorption ? "absorption_hit" : "");
        if(s.stop&&!s.direct())TimeStopManager.finishDance(s.player,s.source);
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
        try {
            try {
                try{if((!complete||s.targetOwner!=null)&&s.stun!=null)s.stun.close();}
                finally{if(s.targetOwner!=null)s.targetOwner.close();}
            } finally { CombatFacing.end(s.player,s.facing); }
            emit(s,complete?FinisherStatePayload.END:FinisherStatePayload.CANCEL,-1,0,reason);
        } finally {
            boolean finished = AbilityTransactions.finish(s.execution);
            s.rage.finish(complete && finished && s.execution.transaction().phase() == AbilityTransaction.Phase.SETTLED);
        }
    }
    public static void cancel(Entity entity,String reason){
        PENDING.remove(entity.getUUID());for(Session s:new ArrayList<>(ACTIVE.values()))if(s.player==entity||!s.settled&&(s.struck==entity||s.core==entity))end(s,false,reason);
    }
    public static void checkPendingEquipment(ServerPlayer player) {
        var pending = PENDING.get(player.getUUID());
        if (pending != null && !pending.equipmentMatches(player)) PENDING.remove(player.getUUID(), pending);
    }
    @SubscribeEvent public static void tracking(PlayerEvent.StartTracking event){
        if(!(event.getEntity() instanceof ServerPlayer observer))return;
        Session s=ACTIVE.get(event.getTarget().getUUID());
        if(s==null||s.player!=event.getTarget()||s.settled)return;
        String replay="tracking/"+Math.max(0,ParryManager.clock(s.player)-s.started);
        PacketDistributor.sendToPlayer(observer,data(s,FinisherStatePayload.BEGIN,-1,0,replay));
        if(s.appeared)PacketDistributor.sendToPlayer(observer,data(s,FinisherStatePayload.SWORDS_APPEAR,-1,0,replay));
        for(int i=0;i<s.action;i++){
            byte stage=s.stop&&(i&1)==0?FinisherStatePayload.THRUST:FinisherStatePayload.SLASH;
            PacketDistributor.sendToPlayer(observer,data(s,stage,s.stop?i/2:i,0,replay));
        }
    }
    @SubscribeEvent public static void left(EntityLeaveLevelEvent e){cancel(e.getEntity(),"removed");}
    @SubscribeEvent public static void teleported(EntityTeleportEvent e){if(!isInternalMovement(e.getEntity()))cancel(e.getEntity(),"teleported");}
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void death(LivingDeathEvent e){
        if(e.isCanceled())return;
        Scope scope=PERMIT.get();Session s=scope==null?null:ACTIVE.get(scope.player.getUUID());
        if(s!=null&&s==scope.session&&s.resolved&&scope.damage==e.getSource()&&s.core==e.getEntity())return;
        cancel(e.getEntity(),"death");
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){cancel(e.getEntity(),"logout");LAST.remove(e.getEntity().getUUID());USED.remove(e.getEntity().getUUID());}
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){cancel(e.getEntity(),"dimension");}
    @SubscribeEvent public static void clone(PlayerEvent.Clone e){cancel(e.getOriginal(),"clone");}
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent e){cancel(e.getEntity(),"mode");}
    @SubscribeEvent public static void stopped(ServerStoppedEvent e){for(Session s:new ArrayList<>(ACTIVE.values()))end(s,false,"server_stopped");PENDING.clear();LAST.clear();USED.clear();PERMIT.remove();INTERNAL_MOVE.remove();}
    public static boolean holdsStop(ServerPlayer p,UUID source){
        Session s=ACTIVE.get(p.getUUID());
        if(s==null || s.player!=p || !s.stop || s.direct() || s.settled || !s.source.equals(source))return false;
        long age=ParryManager.clock(p)-s.started;
        return age>=0 && age<=FinisherTimeline.settlement(true);
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void protectActor(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event){
        if(!(event.getEntity() instanceof ServerPlayer p) || event.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY))return;
        Session s=ACTIVE.get(p.getUUID());
        if(s!=null && s.player==p && FinisherTimeline.protectedAt(s.stop,ParryManager.clock(p)-s.started))event.setCanceled(true);
    }
    private FinisherManager(){}
}
