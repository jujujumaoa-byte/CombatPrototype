package dev.combatprototype.defense;

import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.PunchHandler;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.input.DerivedActions;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.AxeVisualPayload;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

public final class AxeWindup {
    private record Stroke(ServerPlayer owner, ServerLevel level, long began, int slot, ItemStack stack, ItemStack snapshot,
                          Entity target, float strength, Runnable nativeAttack) {
        long age() { return level.getGameTime()-began; }
        boolean valid() {
            return owner.serverLevel()==level && owner.isAlive() && !owner.isRemoved() && !owner.isSpectator() && !owner.isUsingItem()
                    && !owner.isSleeping() && !owner.isPassenger() && owner.containerMenu==owner.inventoryMenu
                    && owner.getInventory().selected==slot && owner.getMainHandItem()==stack && ItemStack.isSameItemSameComponents(stack,snapshot)
                    && !CombatStatus.blocksActions(owner) && !StunManager.isStunned(owner) && !TimeStopManager.isOwnerActive(owner)
                    && !AxeDefense.awaitingContact(owner) && !DerivedActions.preparing(owner);
        }
    }
    private static final Map<ServerPlayer,Stroke> PENDING = new HashMap<>();
    private static Stroke resolving;
    public static boolean ownsInput(ServerPlayer owner) {
        return CombatConfig.AXE_WINDUP.get() && AxeDefense.isAxe(owner.getMainHandItem()) && !TimeStopManager.isOwnerActive(owner);
    }
    public static boolean begin(ServerPlayer owner, Entity target, Runnable nativeAttack) {
        if (!ownsInput(owner) || target==null || PENDING.containsKey(owner)) return false;
        var stroke=new Stroke(owner,owner.serverLevel(),owner.level().getGameTime(),owner.getInventory().selected,owner.getMainHandItem(),
                owner.getMainHandItem().copy(),target,owner.getAttackStrengthScale(.5f),nativeAttack);
        if (!stroke.valid() || !reachable(stroke)) return false;
        PENDING.put(owner,stroke);
        AxeVisualPayload.emit(owner,stroke.began,AxeDefense.counterCleaveReady(owner)?AxeVisualPayload.Phase.TRIAL_COUNTER_CLEAVE:AxeVisualPayload.Phase.TRIAL_CHOP,20,null);
        return true;
    }
    private static boolean reachable(Stroke stroke) {
        var owner=stroke.owner;
        var target=stroke.target;
        var resolved=ForcedHealthDamage.resolve(target);
        return target.level()==stroke.level && !target.isRemoved() && target.isAlive() && target.isAttackable()
                && !target.isSpectator() && !owner.isAlliedTo(target) && owner.serverLevel().getWorldBorder().isWithinBounds(target.blockPosition())
                && (resolved==null || CombatTargets.legal(owner,target,resolved.core()))
                && PunchHandler.targetOnRay(owner,owner.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE),entity->true)==target;
    }
    static void tick() {
        for(var stroke:List.copyOf(PENDING.values())) {
            if (!stroke.valid()) { cancel(stroke.owner); continue; }
            if (stroke.age()<6 || !PENDING.remove(stroke.owner,stroke)) continue;
            if (!reachable(stroke)) continue;
            resolving=stroke;
            try { stroke.nativeAttack.run(); } finally { resolving=null; }
        }
    }
    static void cancel(ServerPlayer owner) {
        var stroke=PENDING.remove(owner);
        if(stroke!=null && owner.level()==stroke.level) AxeVisualPayload.emit(owner,stroke.began,AxeVisualPayload.Phase.TRIAL_CANCEL,0,null);
    }
    public static void checkEquipment(ServerPlayer owner) {
        var stroke=PENDING.get(owner);
        if(stroke!=null && (owner.getInventory().selected!=stroke.slot || owner.getMainHandItem()!=stroke.stack)) cancel(owner);
    }
    static boolean guardPress(ServerPlayer owner) {
        var stroke=PENDING.get(owner);
        if(stroke==null) return true;
        if(stroke.age()>=4) return false;
        cancel(owner);
        return true;
    }
    static void clear() { PENDING.clear(); resolving=null; }
    public static boolean executing(Player owner) { return resolving!=null && resolving.owner==owner; }
    public static float strength(Player owner,float nativeStrength) {return executing(owner)?resolving.strength:nativeStrength;}
    private AxeWindup() {}
}
