package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.control.EntityFreezeManager;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class LivingFreezeMixin {
    @Inject(method = "baseTick", at = @At("HEAD"), cancellable = true)
    private void combatprototype$pauseLivingClock(CallbackInfo ci) {
        LivingEntity living = (LivingEntity)(Object)this;
        if (EntityFreezeManager.isFrozen(living)) { EntityFreezeManager.frozenLivingBaseTick(living); ci.cancel(); }
    }
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;aiStep()V"))
    private void combatprototype$pauseAutonomousSimulation(LivingEntity living, Operation<Void> original) {
        if (!EntityFreezeManager.isFrozen(living)) original.call(living);
    }
    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void combatprototype$freezeTravel(Vec3 input, CallbackInfo ci) {
        if (EntityFreezeManager.isFrozen((LivingEntity)(Object)this)) ci.cancel();
    }
    @Inject(method = {"updatingUsingItem", "updateSwingTime", "jumpFromGround"}, at = @At("HEAD"), cancellable = true)
    private void combatprototype$pauseActions(CallbackInfo ci) {
        if (EntityFreezeManager.isFrozen((LivingEntity)(Object)this)) ci.cancel();
    }
}
