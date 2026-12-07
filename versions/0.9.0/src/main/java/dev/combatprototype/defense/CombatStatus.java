package dev.combatprototype.defense;

import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.finisher.FinisherManager;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;

/** Shared action gates without loading physical-client classes on a dedicated server. */
public final class CombatStatus {
    public static Predicate<Entity> clientPhased = ignored -> false;
    public static boolean isPhased(Entity entity) {
        return entity.level().isClientSide ? clientPhased.test(entity) : EvasiveEffects.isPhased(entity);
    }
    public static boolean blocksActions(Entity entity) { return isPhased(entity) || EntityFreezeManager.isFrozen(entity) || TimeStopGrabManager.isActorActive(entity) || FinisherManager.isActorActive(entity); }
    private CombatStatus() {}
}
