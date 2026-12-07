package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import dev.combatprototype.defense.ParryDamageHistory;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Measures the actual owned write, excluding nested damage/pushes in the knockback event. */
@Mixin(LivingEntity.class)
abstract class ParryKnockbackCaptureMixin {
    @WrapMethod(method = "knockback")
    private void combatprototype$ownKnockbackInvocation(double strength, double ratioX, double ratioZ, Operation<Void> original) {
        LivingEntity target = (LivingEntity) (Object) this;
        if (target.level().isClientSide) { original.call(strength, ratioX, ratioZ); return; }
        var frame = ParryDamageHistory.enterKnockback(target);
        try { original.call(strength, ratioX, ratioZ); }
        finally { ParryDamageHistory.exitKnockback(frame); }
    }

    @WrapOperation(method = "knockback", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(DDD)V"))
    private void combatprototype$measureOwnKnockback(LivingEntity target, double x, double y, double z, Operation<Void> original) {
        var before = target.getDeltaMovement();
        original.call(target, x, y, z);
        if (!target.level().isClientSide)
            ParryDamageHistory.knockbackWrite(target, before, target.getDeltaMovement());
    }
}
