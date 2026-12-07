package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.combatprototype.playerrage.PlayerRageIncoming;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
abstract class PlayerRageHurtMixin {
    @WrapMethod(method = "hurt")
    private boolean combatprototype$ownIncomingDamage(DamageSource source, float amount, Operation<Boolean> original) {
        if (!((Object) this instanceof ServerPlayer player)) return original.call(source, amount);
        var attempt = PlayerRageIncoming.beginHurt(player, source, amount);
        try {
            return original.call(source, amount);
        } finally {
            PlayerRageIncoming.endHurt(attempt);
        }
    }

    @WrapOperation(method = "hurt", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDD)V"))
    private void combatprototype$ownIncomingImpulse(LivingEntity target, double strength, double x, double z,
                                                    Operation<Void> original, @Local(argsOnly = true) DamageSource source) {
        var scope = target instanceof ServerPlayer player ? PlayerRageIncoming.expectHurtKnockback(player, source) : null;
        try {
            original.call(target, strength, x, z);
        } finally {
            PlayerRageIncoming.endHurtKnockback(scope);
        }
    }

    @WrapOperation(method = "causeFallDamage", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private boolean combatprototype$ownLandingHurt(LivingEntity target, DamageSource source, float amount,
                                                   Operation<Boolean> original) {
        var landing = target instanceof ServerPlayer player ? PlayerRageIncoming.authorizeFallHurt(player, source) : null;
        try {
            return original.call(target, source, amount);
        } finally {
            PlayerRageIncoming.endFallHurt(landing);
        }
    }
}
