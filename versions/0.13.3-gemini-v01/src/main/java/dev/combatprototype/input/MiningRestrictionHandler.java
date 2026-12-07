package dev.combatprototype.input;

import dev.combatprototype.CombatMod;
import dev.combatprototype.block.SlashBlockBreaker;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.control.ChargeControl;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Both interaction packets and the actual destruction event are checked, including creative mode. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class MiningRestrictionHandler {
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void leftClick(PlayerInteractEvent.LeftClickBlock event) {
        // ABORT must still be able to clear a previously started vanilla mining operation.
        if (event.getAction() != PlayerInteractEvent.LeftClickBlock.Action.ABORT
                && (!WeaponClassifier.mayMine(event.getEntity()) || ChargeControl.isCharging(event.getEntity()))) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void breakBlock(BlockEvent.BreakEvent event) {
        if (SlashBlockBreaker.isSkillBreak(event.getPlayer(), event.getPos())) return;
        if (!WeaponClassifier.mayMine(event.getPlayer()) || ChargeControl.isCharging(event.getPlayer())) event.setCanceled(true);
    }

    private MiningRestrictionHandler() { }
}
