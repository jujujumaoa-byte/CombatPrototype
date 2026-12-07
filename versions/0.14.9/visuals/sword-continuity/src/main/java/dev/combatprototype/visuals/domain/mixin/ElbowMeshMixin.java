package dev.combatprototype.visuals.domain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.combatprototype.visuals.client.WeaponElbow;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ModelPart.class)
abstract class ElbowMeshMixin {
    @WrapOperation(method="compile",at=@At(value="INVOKE",target="Lnet/minecraft/client/model/geom/ModelPart$Cube;compile(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"))
    private void cspr$mesh(ModelPart.Cube cube,PoseStack.Pose pose,VertexConsumer out,int light,int overlay,int color,Operation<Void> original){
        if(!WeaponElbow.draw((ModelPart)(Object)this,cube,pose,out,light,overlay,color))original.call(cube,pose,out,light,overlay,color);
    }
}
