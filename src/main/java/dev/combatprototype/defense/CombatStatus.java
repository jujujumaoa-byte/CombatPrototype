package dev.combatprototype.defense;

import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;

/** Shared action gates without loading physical-client classes on a dedicated server. */
public final class CombatStatus {
    public static Predicate<Entity> clientPhased = ignored -> false;
    public static Predicate<Entity> clientIntangible = ignored -> false;
    public static Predicate<Entity> clientOrdinaryPhased = ignored -> false;
    public static boolean isPhased(Entity entity) {
        return entity.level().isClientSide ? clientPhased.test(entity) : EvasiveEffects.isPhased(entity);
    }
    public static boolean isIntangible(Entity entity) {
        return entity.level().isClientSide ? clientIntangible.test(entity) : EvasiveEffects.isIntangible(entity);
    }
    public static boolean blocksActions(Entity entity) {
        return isPhased(entity) || isOrdinaryPhased(entity) || EntityFreezeManager.isFrozen(entity) || hasActionSession(entity);
    }
    public static boolean isOrdinaryPhased(Entity entity) {
        return entity.level().isClientSide ? clientOrdinaryPhased.test(entity) : ParryManager.isOrdinaryPhased(entity);
    }
    public static boolean hasActionSession(Entity entity) {
        return TimeStopGrabManager.isActorActive(entity) || FinisherManager.isActorActive(entity)
                || PhaseDashManager.isActorActive(entity) || DimensionCutManager.isActorActive(entity)
                || SusanooManager.isActorActive(entity) || DomainSkills.isCasting(entity) || BodyslamManager.isActorActive(entity);
    }
    private CombatStatus() {}
}
