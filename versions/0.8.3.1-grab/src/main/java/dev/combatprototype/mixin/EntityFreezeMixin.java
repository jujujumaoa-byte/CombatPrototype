package dev.combatprototype.mixin;

import dev.combatprototype.control.EntityFreezeManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class EntityFreezeMixin {
    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void combatprototype$freezeDisplacement(MoverType type, Vec3 motion, CallbackInfo ci) {
        if (EntityFreezeManager.isFrozen((Entity)(Object)this)) ci.cancel();
    }
    @Inject(method = "setPos(DDD)V", at = @At("HEAD"), cancellable = true)
    private void combatprototype$freezePosition(double x, double y, double z, CallbackInfo ci) {
        if (EntityFreezeManager.blocksPositionChange((Entity)(Object)this)) ci.cancel();
    }
    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void combatprototype$freezeTurn(double yaw, double pitch, CallbackInfo ci) {
        if (EntityFreezeManager.isFrozen((Entity)(Object)this)) ci.cancel();
    }
    @ModifyVariable(method = "setYRot", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private float combatprototype$freezeYaw(float requested) {
        Entity entity = (Entity)(Object)this;
        return !entity.level().isClientSide && EntityFreezeManager.isFrozen(entity) ? EntityFreezeManager.frozenYaw(entity) : requested;
    }
    @ModifyVariable(method = "setXRot", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private float combatprototype$freezePitch(float requested) {
        Entity entity = (Entity)(Object)this;
        return !entity.level().isClientSide && EntityFreezeManager.isFrozen(entity) ? EntityFreezeManager.frozenPitch(entity) : requested;
    }
}
