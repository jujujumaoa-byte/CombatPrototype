package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.combatprototype.defense.ParryImpactGuard;
import dev.combatprototype.defense.DefenseProtection;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

/** Platform-provided MixinExtras keeps the exact damage scope correct across all returns/exceptions. */
@Mixin(LivingEntity.class)
abstract class LivingEntityParryMixin {
    @WrapMethod(method = "hurt")
    private boolean combatprototype$parryHurtScope(DamageSource source, float amount, Operation<Boolean> original) {
        LivingEntity target = (LivingEntity) (Object) this;
        if (target.level().isClientSide) return original.call(source, amount);
        if (DefenseProtection.immuneTo(target, source)) return false;
        var attempt = ParryImpactGuard.enter(target, source);
        try {
            boolean hurt = original.call(source, amount);
            // Arrow/mob post-hit knockback and debuffs must also see this particular attack as blocked.
            return !attempt.parried() && hurt;
        } finally { ParryImpactGuard.exit(attempt); }
    }
}
