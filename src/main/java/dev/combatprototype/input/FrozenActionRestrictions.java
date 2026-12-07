package dev.combatprototype.input;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.BodyslamManager;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.defense.TimeStopFlight;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class FrozenActionRestrictions {
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void attack(LivingIncomingDamageEvent event) {
        var source = event.getSource();
        var direct = source.getDirectEntity();
        if (direct != null && TimeStopFlight.supported(direct) && EntityFreezeManager.isFrozen(direct)) {
            event.setCanceled(true);
            return;
        }
        if (source.getEntity() instanceof LivingEntity actor && source.getDirectEntity() == actor && CombatStatus.blocksActions(actor)
                && !TimeStopGrabManager.permitsDamage(source, event.getEntity()) && !FinisherManager.permitsDamage(source,event.getEntity())
                && !PhaseDashManager.permitsDamage(source, event.getEntity()) && !DimensionCutManager.permitsDamage(source, event.getEntity())
                && !SusanooManager.permitsDamage(source, event.getEntity()) && !BodyslamManager.permitsDamage(source, event.getEntity()))
            event.setCanceled(true);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void projectile(EntityJoinLevelEvent event) {
        // Join is also used by chunk restoration and dimension transfers. Deny only a new
        // server-side firing attempt; never discard an existing arrow because its owner froze.
        // Check this before getOwner(): the join event can run before a chunk is fully promoted.
        if (!event.getLevel().isClientSide && !event.loadedFromDisk() && event.getEntity().tickCount == 0
                && event.getEntity() instanceof Projectile projectile
                && projectile.getOwner() instanceof LivingEntity actor && CombatStatus.blocksActions(actor)
                && !SusanooManager.permitsProjectile(projectile, actor))
            event.setCanceled(true);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void teleport(EntityTeleportEvent event) {
        if (!CombatStatus.blocksActions(event.getEntity()) || EvasiveEffects.isInternalMovement(event.getEntity()) || FinisherManager.isInternalMovement(event.getEntity())) return;
        if (event instanceof EntityTeleportEvent.TeleportCommand || event instanceof EntityTeleportEvent.SpreadPlayersCommand)
            EntityFreezeManager.clear(event.getEntity());
        else event.setCanceled(true);
    }
    private FrozenActionRestrictions() {}
}
