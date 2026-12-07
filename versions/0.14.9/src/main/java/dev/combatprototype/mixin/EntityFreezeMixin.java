package dev.combatprototype.mixin;

import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.BodyslamFocus;
import dev.combatprototype.defense.BodyslamManager;
import dev.combatprototype.defense.TimeStopFlight;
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
    @Inject(method = "setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), cancellable = true)
    private void combatprototype$preserveFlightVelocity(Vec3 velocity, CallbackInfo ci) {
        var entity = (Entity)(Object)this;
        if (!entity.level().isClientSide && TimeStopFlight.supported(entity) && EntityFreezeManager.isFrozen(entity)) ci.cancel();
    }
    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void combatprototype$freezeDisplacement(MoverType type, Vec3 motion, CallbackInfo ci) {
        var entity = (Entity)(Object)this;
        if (EntityFreezeManager.isFrozen(entity) || BodyslamManager.controlsMotion(entity)) ci.cancel();
    }
    @Inject(method = "setPos(DDD)V", at = @At("HEAD"), cancellable = true)
    private void combatprototype$freezePosition(double x, double y, double z, CallbackInfo ci) {
        if (EntityFreezeManager.blocksPositionChange((Entity)(Object)this)) ci.cancel();
    }
    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void combatprototype$freezeTurn(double yaw, double pitch, CallbackInfo ci) {
        var entity = (Entity)(Object)this;
        if (EntityFreezeManager.isFrozen(entity) || entity.level().isClientSide && BodyslamFocus.clientTurnLocked.test(entity)) ci.cancel();
    }
    @ModifyVariable(method = "setYRot", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private float combatprototype$freezeYaw(float requested) {
        Entity entity = (Entity)(Object)this;
        if (entity.level().isClientSide) return requested;
        if (EntityFreezeManager.isFrozen(entity)) return EntityFreezeManager.frozenYaw(entity);
        var gaze = BodyslamFocus.facing(entity);
        return gaze == null ? requested : gaze.yaw();
    }
    @ModifyVariable(method = "setXRot", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private float combatprototype$freezePitch(float requested) {
        Entity entity = (Entity)(Object)this;
        if (entity.level().isClientSide) return requested;
        if (EntityFreezeManager.isFrozen(entity)) return EntityFreezeManager.frozenPitch(entity);
        var gaze = BodyslamFocus.facing(entity);
        return gaze == null ? requested : gaze.pitch();
    }
}
