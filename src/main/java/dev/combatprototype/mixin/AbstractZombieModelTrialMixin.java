package dev.combatprototype.mixin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(net.minecraft.client.model.AbstractZombieModel.class)
abstract class AbstractZombieModelTrialMixin {
    @Inject(method="setupAnim(Lnet/minecraft/world/entity/monster/Monster;FFFFF)V",at=@At("TAIL"))
    private void trialPose(net.minecraft.world.entity.monster.Monster actor,float walk,float speed,float age,float yaw,float pitch,CallbackInfo ci){
        dev.combatprototype.client.TrialPoseView.apply((net.minecraft.client.model.HumanoidModel<?>)(Object)this,actor,age);
    }
}
