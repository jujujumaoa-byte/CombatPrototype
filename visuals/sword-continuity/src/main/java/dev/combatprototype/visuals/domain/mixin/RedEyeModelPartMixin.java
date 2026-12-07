package dev.combatprototype.visuals.domain.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.combatprototype.visuals.client.WorldCombatCues;
import java.util.List;
import java.util.Map;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelPart.class)
abstract class RedEyeModelPartMixin implements WorldCombatCues.WarningModelPart {
    @Shadow @Final private Map<String, ModelPart> children;
    @Shadow @Final private List<ModelPart.Cube> cubes;

    @Override
    public Map<String, ModelPart> combatprototype$warningChildren() {
        return children;
    }

    @Override
    public List<ModelPart.Cube> combatprototype$warningCubes() {
        return cubes;
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/geom/ModelPart;translateAndRotate(Lcom/mojang/blaze3d/vertex/PoseStack;)V",
                    shift = At.Shift.AFTER))
    private void combatprototype$captureWarningPose(PoseStack stack, VertexConsumer vertices, int light, int overlay,
                                                   int color, CallbackInfo callback) {
        WorldCombatCues.captureWarningPart((ModelPart) (Object) this, stack.last());
    }
}
