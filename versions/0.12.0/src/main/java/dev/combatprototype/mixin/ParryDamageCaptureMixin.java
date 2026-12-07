package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.defense.PhaseDashManager;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
abstract class ParryDamageCaptureMixin {
    @WrapOperation(method = "hurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDD)V"))
    private void combatprototype$oneDashImpulse(LivingEntity target, double strength, double x, double z, Operation<Void> original,
                                                 @Local(argsOnly = true) DamageSource source) {
        // The dash applies its normal punch impulse once after a confirmed hit, without a wall bonus.
        if (!PhaseDashManager.permitsDamage(source, target)) original.call(target, strength, x, z);
    }

    @WrapMethod(method = "hurt")
    private boolean combatprototype$journalDamage(DamageSource source, float amount, Operation<Boolean> original) {
        LivingEntity target = (LivingEntity) (Object) this;
        if (target.level().isClientSide) return original.call(source, amount);
        var attempt = ParryDamageHistory.enter(target, source);
        boolean completed = false;
        try {
            boolean result = original.call(source, amount);
            completed = true;
            return result;
        } finally {
            ParryDamageHistory.exit(attempt, completed);
        }
    }
}
