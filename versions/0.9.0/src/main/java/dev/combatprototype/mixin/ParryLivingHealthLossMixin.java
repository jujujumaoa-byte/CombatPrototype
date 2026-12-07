package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.defense.ParryDamageHistory;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
abstract class ParryLivingHealthLossMixin {
    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setHealth(F)V"))
    private void combatprototype$measureHealth(LivingEntity target, float value, Operation<Void> original, DamageSource source, float amount) {
        float before = target.getHealth();
        original.call(target, value);
        ParryDamageHistory.healthWrite(target, source, before, target.getHealth());
    }
    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setAbsorptionAmount(F)V"))
    private void combatprototype$measureAbsorption(LivingEntity target, float value, Operation<Void> original, DamageSource source, float amount) {
        float before = target.getAbsorptionAmount();
        original.call(target, value);
        ParryDamageHistory.absorptionWrite(target, source, before, target.getAbsorptionAmount());
    }
}
