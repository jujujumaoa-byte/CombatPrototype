package dev.combatprototype.mixin;

import dev.combatprototype.control.StunManager;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class EntityStunRotationMixin {
    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void combatprototype$stopVoluntaryTurn(double yaw, double pitch, CallbackInfo ci) {
        if ((Entity) (Object) this instanceof net.minecraft.world.entity.LivingEntity living
                && StunManager.isStunned(living) && !StunManager.allowsLook(living)) ci.cancel();
    }
}
