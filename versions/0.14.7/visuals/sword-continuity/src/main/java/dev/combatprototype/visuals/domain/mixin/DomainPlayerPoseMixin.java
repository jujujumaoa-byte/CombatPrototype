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
    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("RETURN"))
    private void combatprototype$applyDomainSigns(LivingEntity player, float limbSwing, float limbAmount,
                                                  float age, float headYaw, float headPitch, CallbackInfo ci) {
        dev.combatprototype.visuals.client.ContactRecoil.player((PlayerModel<?>)(Object)this,player,Mth.clamp(age-player.tickCount,0,1));
        DomainPose.player((PlayerModel<?>)(Object)this, player, Mth.clamp(age - player.tickCount, 0, 1));
    }
}
