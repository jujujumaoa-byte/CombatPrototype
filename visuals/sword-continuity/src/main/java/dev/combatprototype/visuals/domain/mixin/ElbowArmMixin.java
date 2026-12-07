package dev.combatprototype.visuals.domain.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.combatprototype.visuals.client.WeaponElbow;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.world.entity.HumanoidArm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HumanoidModel.class)
abstract class ElbowArmMixin {
    @Inject(method="copyPropertiesTo(Lnet/minecraft/client/model/HumanoidModel;)V",at=@At("RETURN"))
    private void cspr$armor(HumanoidModel<?> target,CallbackInfo callback){WeaponElbow.armor((HumanoidModel<?>)(Object)this,target);}
}
