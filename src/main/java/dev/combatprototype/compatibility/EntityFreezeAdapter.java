package dev.combatprototype.compatibility;

import net.minecraft.world.entity.Entity;

/**
 * Opt-in bridge for custom autonomous logic outside the standard living simulation paths.
 * Change only owned state; leave hurt, death, removal and network processing operational.
 * Never restore health or a whole NBT snapshot when the last freeze source disappears.
 */
public interface EntityFreezeAdapter {
    boolean supports(Entity entity);
    default void onFrozen(Entity entity) {}
    default void tickFrozen(Entity entity) {}
    default void onThawed(Entity entity) {}
}
