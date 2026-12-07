package dev.combatprototype.visuals.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.combatprototype.visuals.client.BStepProtectionMarks;
import dev.combatprototype.visuals.client.BStepProtectionTint;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PlayerRenderer.class)
abstract class BStepHandTintMixin {
    @WrapOperation(method = "renderHand", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/geom/ModelPart;render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;II)V"))
    private void cpvisuals$hand(ModelPart part, PoseStack pose, VertexConsumer vertices, int light, int overlay,
                                Operation<Void> original, @Local(argsOnly = true) AbstractClientPlayer player) {
        float tint = BStepProtectionTint.strength(player);
        if (tint > 0) {
            vertices = BStepProtectionTint.vertices(vertices, tint, () -> BStepProtectionMarks.firstPersonDrawn(player));
        }
        original.call(part, pose, vertices, light, overlay);
    }
}
