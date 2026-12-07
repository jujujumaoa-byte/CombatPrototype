package dev.combatprototype.mixin;

import dev.combatprototype.control.StunManager;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class LivingEntityStunMixin {
    @Inject(method = "aiStep", at = @At("HEAD"))
    private void combatprototype$clearAutonomousInputs(CallbackInfo ci) {
        StunManager.enforce((LivingEntity) (Object) this);
    }

    @ModifyVariable(method = "travel", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Vec3 combatprototype$noVoluntaryTravel(Vec3 requestedInput) {
        return StunManager.isStunned((LivingEntity) (Object) this) ? Vec3.ZERO : requestedInput;
    }

    @Inject(method = "jumpFromGround", at = @At("HEAD"), cancellable = true)
    private void combatprototype$noStunnedJump(CallbackInfo ci) {
        if (StunManager.isStunned((LivingEntity) (Object) this)) ci.cancel();
    }

    @Inject(method = "setSprinting", at = @At("HEAD"), cancellable = true)
    private void combatprototype$noStunnedSprint(boolean sprinting, CallbackInfo ci) {
        if (sprinting && StunManager.isStunned((LivingEntity) (Object) this)) ci.cancel();
    }
}
