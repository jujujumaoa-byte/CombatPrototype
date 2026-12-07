package dev.combatprototype.compatibility;

import dev.combatprototype.defense.ParryDamageRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/**
 * Optional source-context classification for a custom damage system. Return null to decline.
 * Explicit excluded type/tag configuration and the fall-only-dodge rule always take priority.
 */
@FunctionalInterface
public interface ParryDamageAdapter {
    ParryDamageRules.Kind classify(LivingEntity target, DamageSource source);
}
