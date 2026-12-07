package dev.combatprototype.mixin;

import dev.combatprototype.defense.CombatStatus;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class PhaseLivingCollisionMixin {
    @Inject(method = "isPushable", at = @At("HEAD"), cancellable = true)
    private void combatprototype$skipPushableTarget(CallbackInfoReturnable<Boolean> cir) {
        if (CombatStatus.isIntangible((LivingEntity) (Object) this)) cir.setReturnValue(false);
    }
}
