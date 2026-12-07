package dev.combatprototype.visuals.domain.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.combatprototype.visuals.domain.DomainPresentation;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.warden.Warden;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(LivingEntityRenderer.class)
abstract class DomainWardenRenderMixin {
    @WrapMethod(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V")
    private void combatprototype$rise(LivingEntity actor, float yaw, float partial, PoseStack stack,
                                     MultiBufferSource buffers, int light, Operation<Void> original) {
        var pose = actor instanceof Warden ? DomainPresentation.wardenPose(actor, partial) : null;
        if (pose == null) {
            original.call(actor, yaw, partial, stack, buffers, light);
            return;
        }
        stack.pushPose();
        try {
            stack.translate(0, pose.offset(), 0);
            original.call(actor, yaw, partial, stack, buffers, LightTexture.pack(10, 6));
        } finally {
            stack.popPose();
        }
    }
}
