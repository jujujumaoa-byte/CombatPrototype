package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.KnockbackSource;
import dev.combatprototype.attack.ManualMeleeResolvedEvent;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.feedback.CombatSubtitles;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One layer per actual player instance. Consumption belongs to the whole successful manual action. */
@EventBusSubscriber(modid=CombatMod.ID)
public final class PerfectCounterattack {
    public enum Kind { UNARMED, SWORD, PUNCH, SLASH, PHASE_DASH }
    private record Buff(ServerPlayer player,long expires,float damage,int stun,double strength){}
    private static final Map<UUID,Buff> BUFFS=new HashMap<>();
    private static final AtomicLong IDS=new AtomicLong();
    public static long nextActionId(){return IDS.incrementAndGet();}
    public static void grant(ServerPlayer player){
        if(!CombatConfig.PERFECT_DODGE_ENABLED.get()||!player.isAlive()||player.isRemoved())return;
        BUFFS.put(player.getUUID(),new Buff(player,player.level().getGameTime()+CombatConfig.PERFECT_BUFF_TICKS.get(),
                CombatConfig.PERFECT_BONUS_DAMAGE.get().floatValue(),CombatConfig.PERFECT_STUN_TICKS.get(),CombatConfig.PERFECT_EXTRA_KNOCKBACK.get()));
        CombatSubtitles.perfectDodge(player);
    }
    public static int remaining(ServerPlayer player){Buff b=current(player);return b==null?0:(int)Math.max(0,b.expires-player.level().getGameTime());}
    private static Buff current(ServerPlayer player){
        Buff b=BUFFS.get(player.getUUID());if(b!=null&&(b.player!=player||!player.isAlive()||player.isRemoved()||player.level().getGameTime()>=b.expires)){
            BUFFS.remove(player.getUUID(),b);return null;
        }return b;
    }
    public static Action begin(ServerPlayer player,Kind kind,KnockbackSource source){return new Action(player,kind,source,current(player));}
    public static final class Action implements AutoCloseable {
        public final ServerPlayer player;public final Kind kind;public final long id=nextActionId();
        private final KnockbackSource knockbackSource;
        private final Buff buff;private final Set<UUID> armed=new HashSet<>(),augmented=new HashSet<>(),damaged=new HashSet<>();
        private boolean activated,closed;
        private Action(ServerPlayer player,Kind kind,KnockbackSource source,Buff buff){
            this.player=player;this.kind=kind;this.knockbackSource=source;this.buff=buff;
        }
        public float bonus(LivingEntity core){
            if(buff==null||closed||!player.isAlive()||core.level()!=player.level()||(!activated&&player.level().getGameTime()>=buff.expires))return 0;
            armed.add(core.getUUID());return buff.damage;
        }
        public void effective(LivingEntity core,DamageSource source){
            effective(core, source, true);
        }
        /** Count a lethal first component once, without applying control to a totem survivor. */
        public void effective(LivingEntity core,DamageSource source,boolean applyControl){
            if(closed || core instanceof ServerPlayer victim && ParryImpactGuard.rejectedImpulse(victim,source))return;
            damaged.add(core.getUUID());
            if(buff==null||!armed.contains(core.getUUID())||!augmented.add(core.getUUID()))return;
            activated=true;BUFFS.remove(player.getUUID(),buff); // A newly refreshed layer is never removed by an older action.
            if(!applyControl||!core.isAlive()||core.isRemoved()||core.level()!=player.level())return;
            var lease=StunManager.holdForKeepingImpulse(core,buff.stun);
            if(core instanceof ServerPlayer victim&&source!=null&&lease!=null)
                ParryDamageHistory.appendCompensationCleanup(victim,source,player,lease::close);
            Runnable impulse=()->extraKnockback(player,core,buff.strength,kind,knockbackSource,source);
            if(core instanceof ServerPlayer victim&&source!=null)ParryDamageHistory.withExtraKnockback(victim,source,player,impulse);else impulse.run();
        }
        public boolean wasAugmented(LivingEntity core){return augmented.contains(core.getUUID());}
        @Override public void close(){if(closed)return;closed=true;NeoForge.EVENT_BUS.post(new ManualMeleeResolvedEvent(player,id,kind.name(),damaged,activated));}
    }
    static void extraKnockback(ServerPlayer player,LivingEntity target,double strength,Kind kind,KnockbackSource source,DamageSource hit){
        if(strength<=0||!target.isAlive()||target.isRemoved()||target.level()!=player.level())return;
        Vec3 dir=target.position().subtract(player.position()).multiply(1,0,1);
        if(dir.horizontalDistanceSqr()<1.0E-8)dir=player.getLookAngle().multiply(1,0,1);
        if(dir.horizontalDistanceSqr()<1.0E-8)return;
        var frame=ParryDamageHistory.enterKnockback(target);
        try{
        var event=new net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent(target,(float)strength,-dir.x,-dir.z);
        Runnable post=()->NeoForge.EVENT_BUS.post(event);
        if(kind==Kind.PUNCH)dev.combatprototype.attack.KnockbackWallCollision.extendPunchFlight(event,post);else post.run();
        if(event.isCanceled()||!Float.isFinite(event.getStrength())||event.getStrength()<=0||!Double.isFinite(event.getRatioX())||!Double.isFinite(event.getRatioZ()))return;
        Vec3 ratio=new Vec3(event.getRatioX(),0,event.getRatioZ());if(ratio.lengthSqr()<1.0E-10)return;
        double actual = source.effectiveStrength(target, event.getStrength());
        if(actual<=0)return;
        Vec3 impulse=ratio.normalize().scale(-actual),before=target.getDeltaMovement();
        double y=target.onGround()?Math.max(before.y,Math.min(.4,before.y*.5+actual)):before.y;
        Vec3 accepted=AxeImpact.additive(target,hit,impulse.x,y-before.y,impulse.z);
        if(accepted.lengthSqr()==0)return;
        target.setDeltaMovement(before.add(accepted));target.hasImpulse=true;target.hurtMarked=true;
        if (kind == Kind.UNARMED || kind == Kind.PHASE_DASH) dev.combatprototype.attack.KnockbackWallCollision.clear(target);
        ParryDamageHistory.knockbackWrite(target,before,target.getDeltaMovement());
        }finally{ParryDamageHistory.exitKnockback(frame);}
    }
    public static void clear(Entity entity){Buff b=BUFFS.get(entity.getUUID());if(b!=null&&b.player==entity)BUFFS.remove(entity.getUUID());if(entity instanceof ServerPlayer p)CombatSubtitles.clear(p);}
    @SubscribeEvent public static void tick(ServerTickEvent.Post event){BUFFS.values().removeIf(b->!b.player.isAlive()||b.player.isRemoved()||b.player.level().getGameTime()>=b.expires);}
    @SubscribeEvent public static void death(LivingDeathEvent e){clear(e.getEntity());}
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){clear(e.getEntity());}
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){clear(e.getEntity());}
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent e){clear(e.getEntity());}
    @SubscribeEvent public static void clone(PlayerEvent.Clone e){clear(e.getOriginal());clear(e.getEntity());}
    @SubscribeEvent public static void stopped(ServerStoppedEvent e){BUFFS.clear();CombatSubtitles.clearAll();IDS.set(0);}
    private PerfectCounterattack(){}
}
