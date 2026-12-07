package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.combatprototype.defense.AxeImpact;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.defense.SusanooManager;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.warden.SonicBoom;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SonicBoom.class)
abstract class SusanooNativeImpulseMixin {
    @WrapOperation(method = "lambda$tick$2", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private static boolean combatprototype$snapshotSonicGuard(LivingEntity target, DamageSource source, float amount,
                                                             Operation<Boolean> original, @Share("susanooGuard") LocalBooleanRef guarded,
                                                      @Share("axeHit") LocalRef<DamageSource> hit) {
        hit.set(source);
        guarded.set(SusanooManager.shieldsKnockback(target));
        return original.call(target, source, amount);
    }

    @WrapOperation(method = "lambda$tick$2", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;push(DDD)V"))
    private static void combatprototype$guardSonicImpulse(LivingEntity target, double x, double y, double z, Operation<Void> original,
                                                         @Share("susanooGuard") LocalBooleanRef guarded,
                                                          @Share("axeHit") LocalRef<DamageSource> hit) {
        if (guarded.get() || SusanooManager.shieldsKnockback(target)) return;
        var delta = AxeImpact.additive(target, hit.get(), x, y, z);
        if (delta.lengthSqr() > 0) original.call(target, delta.x, delta.y, delta.z);
    }
}
