package dev.combatprototype.compatibility;

import net.minecraft.world.entity.LivingEntity;

/**
 * Optional per-mod bridge for autonomous logic that runs outside vanilla Mob.serverAiStep.
 * Implementations must change only state they own, keep damage/death/networking alive, and
 * release their changes in onStunEnded. Register during mod setup via StunManager.registerAdapter.
 * The base implementation cannot intercept arbitrary boss timers, direct health writes or custom teleports.
 */
public interface EntityControlAdapter {
    boolean supports(LivingEntity entity);

    default void onStunStarted(LivingEntity entity) {}

    default void tickStunned(LivingEntity entity) {}

    default void onStunEnded(LivingEntity entity) {}
}
