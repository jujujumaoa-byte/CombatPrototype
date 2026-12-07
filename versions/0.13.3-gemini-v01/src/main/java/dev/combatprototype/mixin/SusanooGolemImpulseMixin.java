package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.defense.SusanooManager;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(IronGolem.class)
abstract class SusanooGolemImpulseMixin {
    @WrapOperation(method = "doHurtTarget", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private boolean combatprototype$snapshotGolemGuard(Entity target, DamageSource source, float amount,
                                                      Operation<Boolean> original, @Share("susanooGuard") LocalBooleanRef guarded) {
        guarded.set(SusanooManager.shieldsKnockback(target));
        return original.call(target, source, amount);
    }

    @WrapOperation(method = "doHurtTarget", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void combatprototype$guardGolemImpulse(Entity target, Vec3 motion, Operation<Void> original,
                                                   @Share("susanooGuard") LocalBooleanRef guarded) {
        if (!guarded.get() && !SusanooManager.shieldsKnockback(target)) original.call(target, motion);
    }
}
