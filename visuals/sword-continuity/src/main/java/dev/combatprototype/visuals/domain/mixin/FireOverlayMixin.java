package dev.combatprototype.visuals.domain.mixin;
import dev.combatprototype.visuals.client.SusanooFireMesh;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
@Mixin(EntityRenderDispatcher.class)
abstract class FireOverlayMixin {
    @org.spongepowered.asm.mixin.injection.Inject(method="renderFlame",at=@At("HEAD"),cancellable=true)
    private void combatprototype$overlay(com.mojang.blaze3d.vertex.PoseStack stack,net.minecraft.client.renderer.MultiBufferSource buffers,
            Entity entity,org.joml.Quaternionf rotation,org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci){
        if(SusanooFireMesh.owns(entity))ci.cancel();
    }
}
