package dev.combatprototype.visuals.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.combatprototype.visuals.client.BStepProtectionMarks;
import dev.combatprototype.visuals.client.BStepProtectionTint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(ItemInHandRenderer.class)
abstract class BStepHeldItemTintMixin {
    @WrapOperation(method = "renderItem", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/ItemRenderer;renderStatic(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/level/Level;III)V"))
    private void cpvisuals$item(ItemRenderer renderer, LivingEntity entity, ItemStack item, ItemDisplayContext context,
                                boolean left, PoseStack pose, MultiBufferSource buffers, Level level,
                                int light, int overlay, int seed, Operation<Void> original) {
        float weight = 0;
        Runnable onVertex = null;
        if (context.firstPerson()) {
            weight = BStepProtectionTint.strength(entity) * BStepProtectionTint.HELD_ITEM_WEIGHT;
            if (weight > 0) onVertex = () -> BStepProtectionMarks.firstPersonDrawn(entity);
        } else if (context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                || context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND) {
            weight = BStepProtectionTint.worldStrength(entity) * BStepProtectionTint.HELD_ITEM_WEIGHT;
        }
        original.call(renderer, entity, item, context, left, pose, BStepProtectionTint.layers(buffers, weight, onVertex),
                level, light, overlay, seed);
    }

    @ModifyVariable(method = "renderMap", at = @At("HEAD"), argsOnly = true)
    private MultiBufferSource cpvisuals$map(MultiBufferSource buffers) {
        var player = Minecraft.getInstance().player;
        float strength = BStepProtectionTint.strength(player) * BStepProtectionTint.HELD_ITEM_WEIGHT;
        if (strength <= 0) return buffers;
        return BStepProtectionTint.layers(buffers, strength, () -> BStepProtectionMarks.firstPersonDrawn(player));
    }
}
