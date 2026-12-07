package dev.combatprototype.compatibility;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/** Register on the server thread during setup; the first matching adapter owns the mapping and health write. */
public interface SlashTargetAdapter {
    boolean supports(Entity struck);
    /** All parts sharing health must return the same live core. Null opts this entity out safely. */
    LivingEntity healthCore(Entity struck);
    /** Override only for a genuinely custom health system; do not call ordinary hurt/armor calculation. */
    default void subtractHealth(ServerPlayer attacker, LivingEntity core, float amount) {
        core.setHealth(Math.max(0.0F, core.getHealth() - amount));
    }
}
