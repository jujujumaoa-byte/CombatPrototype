package dev.combatprototype.mixin;

import dev.combatprototype.defense.Pacification;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class PacificationHurtByMixin {
    @Inject(method = "setLastHurtByMob", at = @At("HEAD"), cancellable = true)
    private void combatprototype$forgetPacifier(LivingEntity attacker, CallbackInfo callback) {
        if (Pacification.preventsTarget((LivingEntity) (Object) this, attacker)) callback.cancel();
    }
}
