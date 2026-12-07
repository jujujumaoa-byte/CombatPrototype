package dev.combatprototype.compatibility;

import dev.combatprototype.attack.ForcedHealthDamage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/** Register on the server thread during setup; the first matching adapter owns the mapping and protection evidence. */
public interface SlashTargetAdapter {
    record DirectHealthWindow(float minimumHealth, boolean permitsLethal) {}

    boolean supports(Entity struck);
    /** All parts sharing health must return the same live core. Null opts this entity out safely. */
    LivingEntity healthCore(Entity struck);

    default DirectHealthWindow directHealthWindow(ServerPlayer attacker, Entity struck, LivingEntity core, DamageSource source) {
        return null;
    }
    @Deprecated
    default void subtractHealth(ServerPlayer attacker, LivingEntity core, float amount) {
        ForcedHealthDamage.apply(attacker, new ForcedHealthDamage.Target(core, this), amount);
    }
}
