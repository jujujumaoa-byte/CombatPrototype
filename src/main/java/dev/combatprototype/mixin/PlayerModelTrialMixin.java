package dev.combatprototype.mixin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(net.minecraft.client.model.PlayerModel.class)
abstract class PlayerModelTrialMixin {
    @Inject(method="setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",at=@At("TAIL"))
    private void trialPose(net.minecraft.world.entity.LivingEntity actor,float walk,float speed,float age,float yaw,float pitch,CallbackInfo ci){
        dev.combatprototype.client.TrialPoseView.apply((net.minecraft.client.model.HumanoidModel<?>)(Object)this,actor,age);
    }
}
