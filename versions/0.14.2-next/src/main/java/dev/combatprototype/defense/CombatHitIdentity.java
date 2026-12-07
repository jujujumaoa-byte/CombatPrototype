package dev.combatprototype.defense;

import dev.combatprototype.dimensioncut.DimensionCutManager;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/** Only the formal terminal skill may bypass counter-time-stop, not an arbitrary direct HP write. */
final class CombatHitIdentity {
    static boolean canCounter(LivingEntity target, DamageSource source) {
        return !DimensionCutManager.isResolution(source, target) && !BodyslamManager.isSuperImpact(source, target);
    }
    private CombatHitIdentity() {}
}
