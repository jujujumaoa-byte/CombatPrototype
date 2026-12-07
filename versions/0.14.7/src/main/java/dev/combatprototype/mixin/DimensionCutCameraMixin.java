package dev.combatprototype.mixin;

import dev.combatprototype.client.ClientDimensionCutState;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Apply the resource-free external pose after vanilla setup, without rotating the camera entity. */
@Mixin(Camera.class)
abstract class DimensionCutCameraMixin {
    @Shadow protected abstract void setPosition(Vec3 position);
    @Shadow protected abstract void setRotation(float yaw, float pitch, float roll);

    @Inject(method = "setup", at = @At("TAIL"))
    private void combatprototype$dimensionCutCamera(BlockGetter level, Entity entity, boolean detached,
                                                   boolean mirrored, float partialTick, CallbackInfo ci) {
        var pose = ClientDimensionCutState.cameraPose(partialTick);
        if (pose == null) return;
        setPosition(new Vec3(pose.x(), pose.y(), pose.z()));
        setRotation(pose.yaw(), pose.pitch(), 0);
    }
}
