package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.defense.TimeStopManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.decoration.ArmorStand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** ArmorStand bypasses LivingEntity.hurt and returns true even for its harmless first wobble. */
@Mixin(ArmorStand.class)
abstract class ArmorStandDamageMixin {
    @Inject(method = "hurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/decoration/ArmorStand;kill()V"))
    private void combatprototype$countActualDirectBreak(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        combatprototype$effective(source);
    }

    @Inject(method = "causeDamage", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/decoration/ArmorStand;kill()V"))
    private void combatprototype$countActualBurnBreak(ServerLevel level, DamageSource source, float amount, CallbackInfo ci) {
        combatprototype$effective(source);
    }

    @WrapOperation(method = "causeDamage", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/decoration/ArmorStand;setHealth(F)V"))
    private void combatprototype$countActualHealthLoss(ArmorStand stand, float health, Operation<Void> original,
                                                      ServerLevel level, DamageSource source, float amount) {
        float before = stand.getHealth();
        original.call(stand, health);
        if (stand.getHealth() < before) combatprototype$effective(source);
    }

    private void combatprototype$effective(DamageSource source) {
        ArmorStand stand = (ArmorStand) (Object) this;
        if (!stand.level().isClientSide && source.getEntity() instanceof ServerPlayer attacker)
            TimeStopManager.effectiveAttack(attacker, stand);
    }
}
