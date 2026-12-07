package dev.combatprototype.input;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class StunActionRestrictions {
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void attack(AttackEntityEvent event) {
        boolean scheduledGrab = TimeStopGrabManager.isActorActive(event.getEntity())
                && TimeStopGrabManager.consumeAttackPermit(event.getEntity(), event.getTarget());
        boolean scheduledFinisher = FinisherManager.consumeAttackPermit(event.getEntity(), event.getTarget());
        boolean scheduledDash = PhaseDashManager.consumeAttackPermit(event.getEntity(), event.getTarget());
        boolean scheduledDimensionCut = DimensionCutManager.consumeAttackPermit(event.getEntity(), event.getTarget());
        if (StunManager.isStunned(event.getEntity()) || EntityFreezeManager.isFrozen(event.getEntity()) && !scheduledDimensionCut
                || CombatStatus.isPhased(event.getEntity()) && !scheduledFinisher
                || PhaseDashManager.isActorActive(event.getEntity()) && !scheduledDash
                || FinisherManager.isActorActive(event.getEntity()) && !scheduledFinisher
                || TimeStopGrabManager.isActorActive(event.getEntity()) && !scheduledGrab
                || DimensionCutManager.isActorActive(event.getEntity()) && !scheduledDimensionCut) event.setCanceled(true);
    }
    private static void interact(PlayerInteractEvent event) {
        if ((StunManager.isStunned(event.getEntity()) || CombatStatus.blocksActions(event.getEntity())) && event instanceof ICancellableEvent cancellable) cancellable.setCanceled(true);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void rightClickItem(PlayerInteractEvent.RightClickItem event) { interact(event); }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void rightClickBlock(PlayerInteractEvent.RightClickBlock event) { interact(event); }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void entityInteract(PlayerInteractEvent.EntityInteract event) { interact(event); }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void entityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) { interact(event); }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void leftClickBlock(PlayerInteractEvent.LeftClickBlock event) { interact(event); }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void breakBlock(BlockEvent.BreakEvent event) {
        if (StunManager.isStunned(event.getPlayer()) || CombatStatus.blocksActions(event.getPlayer())) event.setCanceled(true);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void useItem(LivingEntityUseItemEvent.Start event) {
        if (StunManager.isStunned(event.getEntity()) || CombatStatus.blocksActions(event.getEntity())) event.setCanceled(true);
    }
    private StunActionRestrictions() {}
}
