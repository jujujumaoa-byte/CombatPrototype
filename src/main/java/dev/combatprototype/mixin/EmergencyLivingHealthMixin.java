package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.combatprototype.playerrage.EmergencyHealth;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class EmergencyLivingHealthMixin {
    @WrapOperation(method = "heal", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;setHealth(F)V"))
    private void combatprototype$routeTreatment(LivingEntity entity, float requestedHealth, Operation<Void> original,
                                                @Local(argsOnly = true) float finalAmount) {
        if (entity instanceof ServerPlayer player && EmergencyHealth.routeTreatment(player, finalAmount)) return;
        original.call(entity, requestedHealth);
    }

    @ModifyVariable(method = "setHealth", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private float combatprototype$constrainEmergencyHealth(float requested) {
        if ((Object) this instanceof ServerPlayer player) return EmergencyHealth.constrainHealthWrite(player, requested);
        return requested;
    }

    @Inject(method = "onAttributeUpdated", at = @At("HEAD"))
    private void combatprototype$capEmergencyTreatment(Holder<Attribute> attribute, CallbackInfo callback) {
        if (attribute.is(Attributes.MAX_HEALTH) && (Object) this instanceof ServerPlayer player) {
            EmergencyHealth.healthForTreatment(player, player.getHealth());
        }
    }
}
