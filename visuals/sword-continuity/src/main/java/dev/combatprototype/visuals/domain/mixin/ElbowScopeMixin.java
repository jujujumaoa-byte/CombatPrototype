package dev.combatprototype.visuals.domain.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.combatprototype.visuals.client.WeaponElbow;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(PlayerRenderer.class)
abstract class ElbowScopeMixin {
    @WrapMethod(method="render(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V")
    private void cspr$render(AbstractClientPlayer player,float yaw,float partial,PoseStack stack,MultiBufferSource buffers,int light,Operation<Void> original){
        var renderer=(PlayerRenderer)(Object)this;var base=renderer.getModel();var model=WeaponElbow.renderModel(player,base);
        var access=(LivingModelAccess)(Object)this;
        var previous=WeaponElbow.begin(player,model);
        dev.combatprototype.visuals.client.RepresentativePose.begin(model);
        try{if(model!=base)access.cspr$model(model);original.call(player,yaw,partial,stack,buffers,light);}
        finally{dev.combatprototype.visuals.client.RepresentativePose.restore(model);if(model!=base)access.cspr$model(base);WeaponElbow.restore(previous);}
    }
}
