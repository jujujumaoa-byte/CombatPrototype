package dev.combatprototype.attack;

import dev.combatprototype.aim.AimGeometry;
import dev.combatprototype.aim.CombatAim;

import dev.combatprototype.CombatMod;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.PerfectDodgeManager;
import dev.combatprototype.state.ChargeKind;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.SweepAttackEvent;

/** A single server release owns all its native attacks, cooldown and health-core reservations. */
@EventBusSubscriber(modid=CombatMod.ID)
public final class OrdinaryMelee {
    private static final ThreadLocal<Frame> CURRENT=new ThreadLocal<>();
    public static final class Frame {
        public final ServerPlayer player;
        public final PerfectCounterattack.Action action;
        public final float strength;
        private final BlackFlashReward.Attack followup;
        public final boolean sprinting;
        private final Set<UUID> visited=new HashSet<>();
        private CombatTargets.Target target;
        private DamageSource source;
        private boolean damaged,wear,exhaustion,inNative;
        private Runnable pendingWear;
        private ItemStack wearStack,wearCopy;
        private Frame(ServerPlayer p,PerfectCounterattack.Kind kind) {
            player = p;
            strength = p.getAttackStrengthScale(.5F);
            sprinting = p.isSprinting();
            action = PerfectCounterattack.begin(p, kind, KnockbackSource.NORMAL);
            followup = new BlackFlashReward.Attack(p);
        }
        public boolean owns(Entity struck){return target!=null&&target.struck()==struck;}
        public boolean damaged(){return damaged;}
        public Entity struck(){return target==null?null:target.struck();}
        public void finishTarget(){if(damaged)action.effective(target.core(),source);}
        public void deferWear(ItemStack stack,Runnable nativeWear){
            if(wear)return;wear=true;wearStack=stack;wearCopy=stack.copy();pendingWear=nativeWear;
        }
        private void completeWear(){
            if(pendingWear==null)return;pendingWear.run();
            if(wearStack.isEmpty()){
                net.neoforged.neoforge.event.EventHooks.onPlayerDestroyItem(player,wearCopy,net.minecraft.world.InteractionHand.MAIN_HAND);
                if(player.getMainHandItem()==wearStack)player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            }
        }
        public boolean exhaustionOnce(){if(exhaustion)return false;exhaustion=true;return true;}
        public boolean enterNative(Entity struck){if(inNative||!owns(struck))return false;inNative=true;return true;}
        public void exitNative(){inNative=false;}
        public boolean hurt(Entity struck,DamageSource source,float amount,java.util.function.BiFunction<DamageSource,Float,Boolean> nativeHurt){
            if(!owns(struck))return nativeHurt.apply(source,amount);
            var core=target.core();this.source=source;
            float before=core.getHealth(),absorption=core.getAbsorptionAmount();
            try(var evidence=PerfectDodgeManager.attack(player,action.id)){
                boolean accepted=followup.contact(core,multiplier -> nativeHurt.apply(source,amount * multiplier + action.bonus(core)));
                damaged=core.getHealth()<before||core.getAbsorptionAmount()<absorption;
                return accepted;
            }
        }
    }
    public static Frame current(Entity player){Frame f=CURRENT.get();return f!=null&&f.player==player?f:null;}
    /** Returns false only for items outside this module; a recognized missed swing is still handled. */
    public enum Contact { UNHANDLED, EMPTY, CONTACT, INTERRUPTED }
    public static boolean perform(ServerPlayer player){return resolve(player) != Contact.UNHANDLED;}
    public static Contact resolve(ServerPlayer player){
        ChargeKind kind=WeaponClassifier.classify(player.getMainHandItem());
        if(kind!=ChargeKind.PUNCH&&kind!=ChargeKind.SWORD)return Contact.UNHANDLED;
        if(current(player)!=null)return Contact.INTERRUPTED; // Permission/damage listeners cannot recursively replay this release.
        var pos=player.position();var level=player.level();ItemStack weapon=player.getMainHandItem();int slot=player.getInventory().selected;
        var volume=new SlashVolume(pos.x,pos.y,pos.z,CombatAim.yaw(player),CombatConfig.ORDINARY_WIDTH.get(),CombatConfig.ORDINARY_HEIGHT.get(),
                kind==ChargeKind.SWORD?CombatConfig.ORDINARY_SWORD_DEPTH.get():CombatConfig.ORDINARY_PUNCH_DEPTH.get());
        var eye = player.getEyePosition();
        var look = CombatAim.look(player);
        boolean requireSight = CombatConfig.COMBAT_AIM_ENABLED.get();
        var targets=CombatTargets.inVolume(player,volume,
                body -> !requireSight || AimGeometry.visiblePoint(player, body.getBoundingBox(), eye, look, -1.000001) != null);
        Frame outer=CURRENT.get(),frame=new Frame(player,kind==ChargeKind.SWORD?PerfectCounterattack.Kind.SWORD:PerfectCounterattack.Kind.UNARMED);
        Contact result=Contact.EMPTY;
        CURRENT.set(frame);
        try{
            for(var target:targets){
                if(!player.isAlive()||player.isRemoved()||player.isSpectator()||player.level()!=level||StunManager.isStunned(player)||CombatStatus.blocksActions(player)
                        ||player.getInventory().selected!=slot||player.getMainHandItem()!=weapon||WeaponClassifier.classify(weapon)!=kind){result=Contact.INTERRUPTED;break;}
                if(!frame.visited.add(target.core().getUUID())||!CombatTargets.legal(player,target.struck(),target.core()))continue;
                result=Contact.CONTACT; // Contact also covers armor, invulnerability, permission vetoes and parries.
                frame.target=target;frame.source=null;frame.damaged=false;
                player.attack(target.struck()); // Native attributes, criticals, armor, enchantments and permissions.
                frame.finishTarget();
            }
        }finally{
            if(outer==null)CURRENT.remove();else CURRENT.set(outer);
            try{frame.completeWear();}finally{player.resetAttackStrengthTicker();frame.action.close();}
        }
        return result;
    }
    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true)
    public static void sweep(SweepAttackEvent event){
        Frame frame=current(event.getEntity());
        if(frame!=null&&frame.owns(event.getTarget())){event.setSweeping(false);event.setCanceled(true);}
    }
    private OrdinaryMelee(){}
}
