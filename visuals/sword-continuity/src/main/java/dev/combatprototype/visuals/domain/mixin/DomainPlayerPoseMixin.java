package dev.combatprototype.visuals.domain.mixin;

import dev.combatprototype.visuals.domain.DomainPose;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerModel.class)
abstract class DomainPlayerPoseMixin {
    @Inject(method="translateToHand",at=@At("RETURN"))
    private void cspr$hand(net.minecraft.world.entity.HumanoidArm arm,com.mojang.blaze3d.vertex.PoseStack stack,CallbackInfo callback){
        dev.combatprototype.visuals.client.WeaponElbow.hand((PlayerModel<?>)(Object)this,arm,stack);
    }
    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("RETURN"))
    private void combatprototype$applyDomainSigns(LivingEntity player, float limbSwing, float limbAmount,
                                                  float age, float headYaw, float headPitch, CallbackInfo ci) {
        dev.combatprototype.visuals.client.ContactRecoil.player((PlayerModel<?>)(Object)this,player,Mth.clamp(age-player.tickCount,0,1));
        dev.combatprototype.visuals.client.CsprAxe.applySupportStep((PlayerModel<?>)(Object)this,player,Mth.clamp(age-player.tickCount,0,1));
        DomainPose.player((PlayerModel<?>)(Object)this, player, Mth.clamp(age - player.tickCount, 0, 1));
    }
}
