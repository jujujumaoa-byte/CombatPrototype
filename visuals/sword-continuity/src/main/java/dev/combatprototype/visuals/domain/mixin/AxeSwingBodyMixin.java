package dev.combatprototype.visuals.domain.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.combatprototype.visuals.client.CsprAxe;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntityRenderer.class)
abstract class AxeSwingBodyMixin {
    @org.spongepowered.asm.mixin.Unique private LivingEntity impact$currentActor;
    @org.spongepowered.asm.mixin.Unique private float impact$currentPartial;
    @org.spongepowered.asm.mixin.injection.ModifyArg(method="render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
        at=@At(value="INVOKE",target="Lnet/minecraft/client/model/EntityModel;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"),index=4)
    private int impact$domainTint(int tint){
        return impact$currentActor==null?tint:dev.combatprototype.visuals.domain.DomainPresentation.silhouette(impact$currentActor,impact$currentPartial,tint);
    }
    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(value = "INVOKE", shift = At.Shift.AFTER,
                    target = "Lnet/minecraft/client/model/EntityModel;setupAnim(Lnet/minecraft/world/entity/Entity;FFFFF)V"))
    private void cspr$alignAxeBody(LivingEntity actor, float yaw, float partialTick, PoseStack stack,
                                   MultiBufferSource buffers, int light, CallbackInfo ci) {
        impact$currentActor=actor;impact$currentPartial=partialTick;
        if (actor instanceof AbstractClientPlayer player &&
                ((LivingEntityRenderer<?, ?>) (Object) this).getModel() instanceof PlayerModel<?> model) {
            CsprAxe.alignSwingBody(player, model);
            dev.combatprototype.visuals.client.WeaponElbow.coverEye(player, model, partialTick);
            dev.combatprototype.visuals.client.RepresentativePose.apply(model, player);
        }
        dev.combatprototype.visuals.client.ImpactFeel.pose(actor,((LivingEntityRenderer<?,?>)(Object)this).getModel(),stack,partialTick);
        if (actor instanceof AbstractClientPlayer player &&
                ((LivingEntityRenderer<?, ?>) (Object) this).getModel() instanceof PlayerModel<?> model) {
            dev.combatprototype.visuals.client.RepresentativePose.capture(model, player);
        }
    }
    @Inject(method="render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",at=@At("RETURN"))
    private void impact$restore(LivingEntity actor,float yaw,float partial,PoseStack stack,MultiBufferSource buffers,int light,CallbackInfo ci){
        impact$currentActor=null;
        dev.combatprototype.visuals.client.ImpactFeel.restore(actor);
    }
}
