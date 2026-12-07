package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.mixin.LivingEntityDamageAccess;
import dev.combatprototype.mixin.ProjectileDodgeAccess;
import dev.combatprototype.mixin.TridentDodgeAccess;
import dev.combatprototype.threat.VanillaThreats;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.SpectralArrow;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Detection only. No entity dimensions, hurt frames or physical collision boxes are changed. */
@EventBusSubscriber(modid=CombatMod.ID)
public final class PerfectDodgeManager {
    private static final class Attack {
        final Entity attacker;final long id;ServerPlayer nearVictim;
        Attack(Entity attacker,long id){this.attacker=attacker;this.id=id;}
    }
    private record Key(UUID attacker,UUID projectile,long action){}
    private static final class Window {
        final ServerPlayer player;final long started;final Set<Key> seen=new HashSet<>();
        boolean rewarded;
        Window(ServerPlayer p,long started){player=p;this.started=started;}
    }
    private record Flight(AbstractArrow arrow,Vec3 from,long tick,Entity owner){}
    private record Incoming(ServerPlayer player,DamageSource source){}
    private static final ThreadLocal<Attack> ATTACK=new ThreadLocal<>();
    private static final ThreadLocal<Incoming> INCOMING=new ThreadLocal<>();
    private static final Map<UUID,Window> WINDOWS=new HashMap<>();
    private static final Map<UUID, Long> READY_TICKS = new HashMap<>();
    private static final Map<UUID,Flight> FLIGHTS=new HashMap<>();

    public static final class Scope implements AutoCloseable {
        private final Runnable restore;private boolean closed;
        private Scope(Runnable restore){this.restore=restore;}
        @Override public void close(){if(!closed){closed=true;restore.run();}}
    }
    public static Scope attack(Entity attacker,long id){
        Attack previous=ATTACK.get();ATTACK.set(new Attack(attacker,id));
        return new Scope(()->{if(previous==null)ATTACK.remove();else ATTACK.set(previous);});
    }
    /** A real ServerPlayer.hurt call may reach native validation and the existing incoming event.
     * Only B-step and legacy micro invulnerability queries are suppressed. Other immunity and cancellation win. */
    public static Scope incoming(ServerPlayer player,DamageSource source){
        Incoming previous=INCOMING.get();INCOMING.set(new Incoming(player,source));
        return new Scope(()->{if(previous==null)INCOMING.remove();else INCOMING.set(previous);});
    }
    public static boolean evaluating(Entity entity,DamageSource source){var i=INCOMING.get();return i!=null&&i.player==entity&&i.source==source;}
    public static boolean shouldEvaluate(ServerPlayer player,DamageSource source,float amount){
        return (BStepManager.immuneTo(player,source)||legacyProtects(player,source))&&enemy(player,source)
                &&Float.isFinite(amount)&&amount>0&&!TimeStopManager.isOwnerActive(player)&&!EvasiveEffects.immuneTo(player,source)
                &&!ParryManager.basicStartupProtects(player,source)&&!ParryManager.ordinaryPhaseProtects(player,source);
    }
    private static boolean legacyProtects(ServerPlayer player, DamageSource source) {
        return CombatConfig.PERFECT_DODGE_ENABLED.get()&&MicroDodgeManager.immuneTo(player,source);
    }
    private static boolean enemy(ServerPlayer player,DamageSource source){
        if(source==null||!EvasiveEffects.dodgeProtects(source,false)||!(source.getEntity() instanceof LivingEntity attacker)
                ||attacker==player||attacker.level()!=player.level()||!attacker.isAlive()||attacker.isRemoved()
                ||attacker.isAlliedTo(player)||player.isAlliedTo(attacker))return false;
        if(attacker instanceof OwnableEntity pet&&player.getUUID().equals(pet.getOwnerUUID()))return false;
        return !(attacker instanceof Player p)||player.server.isPvpAllowed()&&p.canHarmPlayer(player)&&player.canHarmPlayer(p);
    }
    private static boolean validDamage(ServerPlayer player,DamageSource source,float amount,boolean forced){
        if(!shouldEvaluate(player,source,amount)||!player.isAlive()||player.isSpectator())return false;
        try(var ignored=incoming(player,source)){if(player.isInvulnerableTo(source)||player.getAbilities().invulnerable&&!source.is(DamageTypeTags.BYPASSES_INVULNERABILITY))return false;}
        if(forced)return true; // The existing forced-health path intentionally bypasses armor, shields and hurt frames.
        if(((dev.combatprototype.mixin.ServerPlayerDodgeAccess)player).combatprototype$spawnInvulnerability()>0&&!source.is(DamageTypeTags.BYPASSES_INVULNERABILITY))return false;
        var access=(LivingEntityDamageAccess)player;
        if(player.invulnerableTime>10&&!OrdinaryDamage.bypassesCooldown(player,source)
                &&!source.is(DamageTypeTags.BYPASSES_COOLDOWN)&&amount<=access.combatprototype$lastHurt())return false;
        if(access.combatprototype$blocked(source))return false;
        if(source.is(DamageTypeTags.IS_FIRE)&&player.hasEffect(MobEffects.FIRE_RESISTANCE))return false;
        var resistance=player.getEffect(MobEffects.DAMAGE_RESISTANCE);
        return resistance==null||resistance.getAmplifier()<4||source.is(DamageTypeTags.BYPASSES_RESISTANCE)||source.is(DamageTypeTags.BYPASSES_EFFECTS);
    }
    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true)
    public static void incomingDamage(LivingIncomingDamageEvent event){
        if(!(event.getEntity() instanceof ServerPlayer player)||!evaluating(player,event.getSource()))return;
        boolean bStep=BStepManager.immuneTo(player,event.getSource());
        if(!bStep&&!legacyProtects(player,event.getSource()))return;
        if(ParryImpactGuard.isParried(player,event.getSource())||ParryManager.ordinaryPhaseProtects(player,event.getSource()))return;
        if(event.isCanceled()){
            // A real projectile impact rejected by another mod must not return as a near-miss reward afterwards.
            if(!bStep&&event.getSource().getDirectEntity() instanceof AbstractArrow&&enemy(player,event.getSource()))remember(player,event.getSource());
            return;
        }
        Attack active=ATTACK.get();
        if(validDamage(player,event.getSource(),event.getAmount(),false)){
            if(bStep) VanillaThreats.observeBStep(player,event.getSource());
            else reward(player,event.getSource(),active!=null&&active.nearVictim==player
                    ?PerfectDodgeEvent.Evidence.VIRTUAL_MELEE:PerfectDodgeEvent.Evidence.INTERCEPTED_DAMAGE);
        }
        event.setCanceled(true);
    }
    public static void forcedIntercept(Entity target,DamageSource source,float amount){
        if(target instanceof ServerPlayer player&&legacyProtects(player,source)&&!BStepManager.immuneTo(player,source)
                &&validDamage(player,source,amount,true))reward(player,source,PerfectDodgeEvent.Evidence.INTERCEPTED_DAMAGE);
    }
    private static Key key(DamageSource source){
        Entity attacker=source.getEntity(),direct=source.getDirectEntity();
        if(direct instanceof AbstractArrow)return new Key(attacker.getUUID(),direct.getUUID(),0);
        Attack active=ATTACK.get();
        return new Key(attacker.getUUID(),null,active!=null&&active.attacker==attacker?active.id:PerfectCounterattack.nextActionId());
    }
    private static void reward(ServerPlayer player,DamageSource source,PerfectDodgeEvent.Evidence evidence){
        if (cooldownRemaining(player) > 0) return;
        Key key = remember(player, source);
        if (key == null) return;
        Window window = WINDOWS.get(player.getUUID());
        if (window.rewarded) return;
        window.rewarded = true;
        READY_TICKS.put(player.getUUID(), ParryManager.clock(player) + CombatConfig.PERFECT_DODGE_COOLDOWN.get());
        ParryManager.clearCooldownForPerfectDodge(player);
        PerfectCounterattack.grant(player);
        PerfectDodgePunch.grant(player);
        NeoForge.EVENT_BUS.post(new PerfectDodgeEvent(player,source.getEntity(),key.action,MicroDodgeManager.protectionKey(player),evidence));
    }
    private static Key remember(ServerPlayer player,DamageSource source){
        long started=MicroDodgeManager.protectionKey(player);if(started<0||!CombatConfig.PERFECT_DODGE_ENABLED.get())return null;
        Window window=WINDOWS.get(player.getUUID());
        if(window==null||window.player!=player||window.started!=started){window=new Window(player,started);WINDOWS.put(player.getUUID(),window);}
        Key key=key(source);return window.seen.add(key)?key:null;
    }
    /** Vanilla Mob.doHurtTarget is an actual committed attack. Never infer a hit from a swing animation.
     * Only its intended victim can qualify; neighbouring players are not victims of a single-target attack. */
    public static void meleeNearMiss(Mob attacker,Entity intended,DamageSource source,float amount,AABB actualReach){
        if(!(intended instanceof ServerPlayer player)||!legacyProtects(player,source)
                ||!attacker.getClass().getName().startsWith("net.minecraft.")||!validDamage(player,source,amount,false)
                ||actualReach.intersects(player.getBoundingBox())||!attacker.hasLineOfSight(player))return;
        Attack active=ATTACK.get();if(active!=null&&active.attacker==attacker&&actualReach.intersects(virtualBox(player)))active.nearVictim=player;
    }
    public static AABB virtualBox(ServerPlayer player){return player.getBoundingBox().inflate(CombatConfig.PERFECT_VIRTUAL_PADDING.get(),0,CombatConfig.PERFECT_VIRTUAL_PADDING.get());}
    private static boolean vanillaFlight(AbstractArrow arrow){
        return (arrow.getClass()==Arrow.class||arrow.getClass()==SpectralArrow.class||arrow.getClass()==ThrownTrident.class)
                &&!arrow.isRemoved()&&!arrow.isNoPhysics()&&!((ProjectileDodgeAccess)arrow).combatprototype$inGround()
                &&arrow.getBaseDamage()>0&&!EntityFreezeManager.isFrozen(arrow)
                &&(!(arrow instanceof ThrownTrident trident)||!((TridentDodgeAccess)trident).combatprototype$dealtDamage());
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void projectileBefore(EntityTickEvent.Pre event){
        if(event.getEntity() instanceof AbstractArrow arrow&&!arrow.level().isClientSide&&vanillaFlight(arrow))
            FLIGHTS.put(arrow.getUUID(),new Flight(arrow,arrow.position(),arrow.level().getGameTime(),arrow.getOwner()));
    }
    @SubscribeEvent public static void projectileAfter(EntityTickEvent.Post event){
        if(!(event.getEntity() instanceof AbstractArrow arrow)||arrow.level().isClientSide)return;
        Flight f=FLIGHTS.remove(arrow.getUUID());
        if(f==null||f.arrow!=arrow||f.tick!=arrow.level().getGameTime()||f.owner!=arrow.getOwner()||!vanillaFlight(arrow))return;
        Vec3 to=arrow.position();double distance=f.from.distanceToSqr(to);if(distance<1.0E-8||distance>128*128)return;
        // A real travelled segment, clipped to real blocks. No velocity extrapolation through walls.
        var block=arrow.level().clip(new ClipContext(f.from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,arrow));
        if(block.getType()!=HitResult.Type.MISS)to=block.getLocation();
        DamageSource source=arrow instanceof ThrownTrident?arrow.damageSources().trident(arrow,f.owner):arrow.damageSources().arrow(arrow,f.owner);
        float amount=(float)Math.min(Float.MAX_VALUE,arrow instanceof ThrownTrident?8:Math.ceil(Math.sqrt(distance)*arrow.getBaseDamage()));
        for(ServerPlayer player:MicroDodgeManager.protectedPlayers()){
            if(player.level()!=arrow.level()||BStepManager.immuneTo(player,source)||!validDamage(player,source,amount,false))continue;
            // Native projectile tracing already inflates entity targets by 0.3; our configurable pad is additional and horizontal only.
            AABB virtual=virtualBox(player).inflate(.3);
            if(virtual.contains(f.from)||virtual.clip(f.from,to).isPresent())reward(player,source,PerfectDodgeEvent.Evidence.PROJECTILE_SEGMENT);
        }
    }
    public static int cooldownRemaining(ServerPlayer player) {
        Long ready = READY_TICKS.get(player.getUUID());
        return ready == null ? 0 : (int) Math.max(0, ready - ParryManager.clock(player));
    }
    static void clearCooldown(ServerPlayer player) { READY_TICKS.remove(player.getUUID()); }
    public static void clear(Entity entity){Window w=WINDOWS.get(entity.getUUID());if(w!=null&&w.player==entity)WINDOWS.remove(entity.getUUID(),w);}
    @SubscribeEvent public static void tick(ServerTickEvent.Post event){
        WINDOWS.values().removeIf(w->MicroDodgeManager.protectionKey(w.player)!=w.started);
        long now = event.getServer().overworld().getGameTime();
        READY_TICKS.values().removeIf(ready -> ready <= now);
        FLIGHTS.values().removeIf(f->f.arrow.isRemoved()||f.tick!=f.arrow.level().getGameTime());
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event){WINDOWS.clear();READY_TICKS.clear();FLIGHTS.clear();ATTACK.remove();INCOMING.remove();}
    private PerfectDodgeManager(){}
}
