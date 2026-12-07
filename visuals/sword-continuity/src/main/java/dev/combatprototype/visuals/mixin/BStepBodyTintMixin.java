package dev.combatprototype.visuals.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalFloatRef;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.combatprototype.visuals.client.BStepProtectionTint;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.CapeLayer;
import net.minecraft.client.renderer.entity.layers.CustomHeadLayer;
import net.minecraft.client.renderer.entity.layers.ElytraLayer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntityRenderer.class)
abstract class BStepBodyTintMixin {
    private static final String RENDER = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V";

    @Inject(method = RENDER, at = @At("HEAD"))
    private void cpvisuals$sample(LivingEntity entity, float yaw, float partial, PoseStack pose,
                                  MultiBufferSource buffers, int light, CallbackInfo callback,
                                  @Share("cpvisuals$bStepTint") LocalFloatRef tint) {
        if (entity instanceof AbstractClientPlayer) {
            tint.set(BStepProtectionTint.worldStrength(entity));
        }
    }

    @WrapOperation(method = RENDER, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"))
    private void cpvisuals$skin(EntityModel<?> model, PoseStack pose, VertexConsumer vertices, int light, int overlay,
                                int color, Operation<Void> original,
                                @Share("cpvisuals$bStepTint") LocalFloatRef tint) {
        original.call(model, pose, vertices, light, overlay, BStepProtectionTint.color(color, tint.get()));
    }

    @WrapOperation(method = RENDER, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/layers/RenderLayer;render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/entity/Entity;FFFFFF)V"))
    private void cpvisuals$equipment(RenderLayer<?, ?> layer, PoseStack pose, MultiBufferSource buffers,
                                     int light, Entity player, float walk, float stride, float partial,
                                     float age, float yaw, float pitch, Operation<Void> original,
                                     @Share("cpvisuals$bStepTint") LocalFloatRef tint) {
        if (layer instanceof HumanoidArmorLayer<?, ?, ?> || layer instanceof CapeLayer
                || layer instanceof ElytraLayer<?, ?> || layer instanceof CustomHeadLayer<?, ?>) {
            buffers = BStepProtectionTint.layers(buffers, tint.get(), null);
        }
        original.call(layer, pose, buffers, light, player, walk, stride, partial, age, yaw, pitch);
    }
}
