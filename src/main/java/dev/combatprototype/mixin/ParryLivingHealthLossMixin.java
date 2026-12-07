package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.attack.SpareDamage;
import dev.combatprototype.defense.ParryDamageHistory;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

@Mixin(LivingEntity.class)
abstract class ParryLivingHealthLossMixin {
    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/common/damagesource/DamageContainer;getNewDamage()F"),
            slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setAbsorptionAmount(F)V")))
    private float combatprototype$limitSparedDamage(DamageContainer container, Operation<Float> original) {
        return SpareDamage.limit((LivingEntity) (Object) this, container, original.call(container));
    }

    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setHealth(F)V"))
    private void combatprototype$measureHealth(LivingEntity target, float value, Operation<Void> original, DamageSource source, float amount) {
        float before = target.getHealth();
        original.call(target, value);
        float after = target.getHealth();
        OrdinaryDamage.healthWrite(target, source, before, after);
        ParryDamageHistory.healthWrite(target, source, before, after);
    }
    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setAbsorptionAmount(F)V"))
    private void combatprototype$measureAbsorption(LivingEntity target, float value, Operation<Void> original, DamageSource source, float amount) {
        float before = target.getAbsorptionAmount();
        original.call(target, value);
        float after = target.getAbsorptionAmount();
        OrdinaryDamage.absorptionWrite(target, source, before, after);
        ParryDamageHistory.absorptionWrite(target, source, before, after);
    }
}
