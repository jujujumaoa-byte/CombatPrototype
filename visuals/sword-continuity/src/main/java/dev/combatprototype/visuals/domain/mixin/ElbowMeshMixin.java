package dev.combatprototype.visuals.domain.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.combatprototype.visuals.client.WeaponElbow;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.List;
import java.util.Map;

@Mixin(value=ModelPart.class,priority=1500)
abstract class ElbowMeshMixin {
    @Shadow @Final private List<ModelPart.Cube> cubes;
    @Shadow @Final private Map<String,ModelPart> children;
    @Inject(method="render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V",at=@At("HEAD"),cancellable=true)
    private void cspr$segments(PoseStack stack,VertexConsumer out,int light,int overlay,int color,CallbackInfo ci){
        if(WeaponElbow.renderPart((ModelPart)(Object)this,stack,out,light,overlay,color,cubes,children))ci.cancel();
    }
}
