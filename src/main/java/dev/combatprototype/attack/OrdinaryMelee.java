package dev.combatprototype.attack;

import dev.combatprototype.aim.AimGeometry;
import dev.combatprototype.aim.CombatAim;

import dev.combatprototype.CombatMod;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.BStepManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.PerfectDodgeManager;
import dev.combatprototype.playerrage.PlayerRage;
import dev.combatprototype.playerrage.PlayerRageLedger.AttackKind;
import dev.combatprototype.state.ChargeKind;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.SweepAttackEvent;

/** A single server release owns all its native attacks, cooldown and health-core reservations. */
@EventBusSubscriber(modid=CombatMod.ID)
public final class OrdinaryMelee {
    private static final int NATIVE_PHASE = 0;
    private static final ThreadLocal<Frame> CURRENT=new ThreadLocal<>();
    public static final class Frame {
        public final ServerPlayer player;
        public final PerfectCounterattack.Action action;
        public final float strength;
        private final BlackFlashReward.Attack followup;
        private final OrdinaryDamage.Ledger ledger;
        private final ChargeKind kind;
        private final Level level;
        private final ItemStack weapon;
        private final int slot;
        public final boolean sprinting;
        private final Set<UUID> visited=new HashSet<>();
        private CombatTargets.Target target;
        private DamageSource source;
        private OrdinaryDamage.Receipt receipt;
        private boolean credited,revoltSettled,wear,exhaustion,inNative;
        private Runnable pendingWear;
        private ItemStack wearStack,wearCopy;
        private Frame(ServerPlayer p,ChargeKind kind,long attackId) {
            player = p;
            this.kind = kind;
            level = p.level();
            weapon = p.getMainHandItem();
            slot = p.getInventory().selected;
            strength = p.getAttackStrengthScale(.5F);
            sprinting = p.isSprinting();
            action = PerfectCounterattack.begin(p, kind==ChargeKind.SWORD?PerfectCounterattack.Kind.SWORD:PerfectCounterattack.Kind.UNARMED, KnockbackSource.NORMAL);
            ledger = new OrdinaryDamage.Ledger(attackId == 0 ? action.id : attackId);
            followup = new BlackFlashReward.Attack(p);
        }
        public boolean owns(Entity struck){return target!=null&&target.struck()==struck;}
        public boolean damaged(){return receipt!=null&&receipt.effective();}
        public Entity struck(){return target==null?null:target.struck();}
        public void finishTarget(){
            if(credited||!damaged())return;
            credited=true;
            revoltSettled = RevoltAttackResult.settle(player, target.struck(), target.core(), false);
            action.effective(target.core(),source);
            BStepManager.reinforceKnockback(player, target.core(), source, receipt.reinforcementId());
        }
        private boolean canContinue(){
            return player.isAlive()&&!player.isRemoved()&&!player.isSpectator()&&player.level()==level
                    &&!StunManager.isStunned(player)&&!CombatStatus.blocksActions(player)
                    &&player.getInventory().selected==slot&&player.getMainHandItem()==weapon&&WeaponClassifier.classify(weapon)==kind;
        }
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
            if(!canContinue()||AimGeometry.visiblePoint(player,struck.getBoundingBox(),player.getEyePosition(),CombatAim.look(player),-1.000001)==null)return false;
            var core=target.core();this.source=source;
            try(var evidence=PerfectDodgeManager.attack(player,action.id)){
                return followup.contact(core,multiplier -> {
                    receipt=ledger.settleReinforceable(target,NATIVE_PHASE,source, bonus ->
                            nativeHurt.apply(source, amount * multiplier + action.bonus(core) + (float) bonus));
                    return receipt.accepted();
                },this::damaged);
            }
        }
    }
    public static Frame current(Entity player){Frame f=CURRENT.get();return f!=null&&f.player==player?f:null;}
    /** Returns false only for items outside this module; a recognized missed swing is still handled. */
    public enum Contact { UNHANDLED, EMPTY, CONTACT, INTERRUPTED }
    public static boolean perform(ServerPlayer player){return resolve(player) != Contact.UNHANDLED;}
    public static Contact resolve(ServerPlayer player){return resolve(player, true);}
    public static Contact resolve(ServerPlayer player, boolean allowPressure){return resolve(player, allowPressure, receipt -> {});}
    /** The caller gets one immutable receipt per dispatched target after its native attack and hit credit. */
    public static Contact resolve(ServerPlayer player,Consumer<OrdinaryDamage.Receipt> receipts){
        return resolve(player, true, receipts);
    }

    private static Contact resolve(ServerPlayer player, boolean allowPressure, Consumer<OrdinaryDamage.Receipt> receipts){
        ChargeKind kind = WeaponClassifier.classify(player.getMainHandItem());
        if (kind != ChargeKind.PUNCH && kind != ChargeKind.SWORD) return Contact.UNHANDLED;
        if (current(player) != null) return Contact.INTERRUPTED;
        boolean sword = kind == ChargeKind.SWORD;
        var action = new OrdinaryActionEvent.Action(player, PerfectCounterattack.nextActionId(), 0,
                sword ? OrdinaryActionEvent.Route.SWORD_COMPAT : OrdinaryActionEvent.Route.FIST,
                sword ? null : PunchPrototype.NEUTRAL, sword ? 30 : 25, 20);
        boolean ordinaryPressure = allowPressure && OrdinaryActionEvent.permitsPressure(player);
        var effective = new boolean[1];
        var rage = commitRage(player, kind);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new OrdinaryActionEvent.Committed(action));
        try {
            var result = resolve(action, ordinaryPressure, rage, receipt -> {
                effective[0] |= receipt.effective();
                OrdinaryActionEvent.publish(action, receipt);
                receipts.accept(receipt);
            });
            rage.finish(result != Contact.INTERRUPTED && result != Contact.UNHANDLED);
            return result;
        } finally {
            OrdinaryActionEvent.finished(action, effective[0]);
        }
    }

    private static SlashVolume volume(ServerPlayer player, ChargeKind kind) {
        var pos = player.position();
        return new SlashVolume(pos.x, pos.y, pos.z, CombatAim.yaw(player), CombatConfig.ORDINARY_WIDTH.get(),
                CombatConfig.ORDINARY_HEIGHT.get(), kind == ChargeKind.SWORD
                ? CombatConfig.ORDINARY_SWORD_DEPTH.get() : CombatConfig.ORDINARY_PUNCH_DEPTH.get());
    }

    static PlayerRage.Attack commitRage(ServerPlayer player, ChargeKind kind) {
        return PlayerRage.commit(player, AttackKind.NORMAL, CombatTargets.inVolume(player, volume(player, kind)));
    }

    static Contact resolve(OrdinaryActionEvent.Action ordinary, boolean ordinaryPressure, PlayerRage.Attack rage,
                           Consumer<OrdinaryDamage.Receipt> receipts) {
        ServerPlayer player = ordinary.player();
        ChargeKind kind=WeaponClassifier.classify(player.getMainHandItem());
        if(kind!=ChargeKind.PUNCH&&kind!=ChargeKind.SWORD)return Contact.UNHANDLED;
        if(current(player)!=null)return Contact.INTERRUPTED; // Permission/damage listeners cannot recursively replay this release.
        var volume = volume(player, kind);
        var eye = player.getEyePosition();
        var look = CombatAim.look(player);
        var targets=CombatTargets.inVolume(player,volume,
                body -> AimGeometry.visiblePoint(player, body.getBoundingBox(), eye, look, -1.000001) != null);
        Frame outer=CURRENT.get(),frame=new Frame(player,kind,ordinary.attackId());
        boolean sword = kind == ChargeKind.SWORD;
        boolean pressureRoute = ordinaryPressure
                && ordinary.route() == (sword ? OrdinaryActionEvent.Route.SWORD_COMPAT : OrdinaryActionEvent.Route.FIST);
        int baseStaggerTicks = sword ? OrdinaryActionEvent.SWORD_COMPAT_STAGGER_TICKS : PunchPrototype.NEUTRAL.stagger;
        Contact result=Contact.EMPTY;
        CURRENT.set(frame);
        try{
            for(var target:targets){
                if(!frame.canContinue()){result=Contact.INTERRUPTED;break;}
                if(!frame.visited.add(target.core().getUUID())||!CombatTargets.legal(player,target.struck(),target.core()))continue;
                result=Contact.CONTACT; // Contact also covers armor, invulnerability, permission vetoes and parries.
                frame.target=target;frame.source=null;frame.credited=false;frame.revoltSettled=false;
                frame.receipt=frame.ledger.notAttempted(target,NATIVE_PHASE);
                boolean pressure = pressureRoute && OrdinaryActionEvent.permitsPressure(player);
                try (var contact = rage.contact(target, null)) {
                    player.attack(target.struck()); // Native attributes, criticals, armor, enchantments and permissions.
                }
                frame.finishTarget();
                if (pressure && !frame.revoltSettled) OrdinaryActionEvent.applyPressure(ordinary, target, frame.receipt, baseStaggerTicks);
                receipts.accept(frame.receipt);
            }
            if (!frame.canContinue()) rage.reject();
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
