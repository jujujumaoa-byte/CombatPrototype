package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.client.ClientBodyslamFocus;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GameRenderer.class)
abstract class BodyslamCameraMixin {
    @Unique private boolean combatprototype$openingShot;

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;setup(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;ZZF)V"))
    private void combatprototype$frameOpening(Camera camera, BlockGetter level, Entity entity, boolean detached,
                                                boolean mirrored, float partial, Operation<Void> original, DeltaTracker delta) {
        original.call(camera, level, entity, detached, mirrored, partial);
        // After camera setup, including third-party return hooks, and before frustum setup.
        var shot = ClientBodyslamFocus.shot(delta.getGameTimeDeltaPartialTick(true));
        combatprototype$openingShot = shot != null;
        if (shot == null) return;
        var access = (BodyslamCameraAccess)(Object)camera;
        access.combatprototype$setPosition(shot.position());
        access.combatprototype$setRotation(shot.yaw(), shot.pitch(), shot.roll());
        access.combatprototype$setDetached(true);
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;renderItemInHand(Lnet/minecraft/client/Camera;FLorg/joml/Matrix4f;)V"))
    private void combatprototype$openingHands(GameRenderer renderer, Camera camera, float partial, Matrix4f pose,
                                                Operation<Void> original) {
        if (!combatprototype$openingShot) original.call(renderer, camera, partial, pose);
    }
}
