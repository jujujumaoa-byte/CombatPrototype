package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.combatprototype.attack.LethalDamage;
import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.attack.SpareDamage;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.defense.PhaseDashManager;
import java.util.Stack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class ParryDamageCaptureMixin {
    @Shadow protected Stack<DamageContainer> damageContainers;

    @WrapOperation(method = "hurt", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/common/CommonHooks;onEntityIncomingDamage(Lnet/minecraft/world/entity/LivingEntity;Lnet/neoforged/neoforge/common/damagesource/DamageContainer;)Z"))
    private boolean combatprototype$axeDefense(LivingEntity target, DamageContainer damage, Operation<Boolean> original) {
        if (original.call(target, damage)) {
            if (OrdinaryDamage.tracks(target)) damageContainers.remove(damage);
            return true;
        }
        if (!(target instanceof ServerPlayer player) || !AxeDefense.defendFirst(player, damage)) return false;
        dev.combatprototype.attack.CombatHitScope.onDefense(target, damage.getSource());
        // The pinned NeoForge incoming-cancel branch returns before its usual container pop.
        damageContainers.remove(damage);
        return true;
    }

    @WrapOperation(method = "hurt", at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
            target = "Lnet/minecraft/world/entity/LivingEntity;invulnerableTime:I"))
    private int combatprototype$ordinaryCooldownGate(LivingEntity target, Operation<Integer> original,
                                                      @Local(argsOnly = true) DamageSource source) {
        return OrdinaryDamage.bypassesCooldown(target, source) ? 0 : original.call(target);
    }

    @WrapOperation(method = "hurt", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD, ordinal = 1,
            target = "Lnet/minecraft/world/entity/LivingEntity;lastHurt:F"))
    private void combatprototype$ordinaryLastHurt(LivingEntity target, float amount, Operation<Void> original,
                                                  @Local(argsOnly = true) DamageSource source) {
        if (!OrdinaryDamage.bypassesCooldown(target, source)) original.call(target, amount);
    }

    @WrapOperation(method = "hurt", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lnet/minecraft/world/entity/LivingEntity;invulnerableTime:I"))
    private void combatprototype$ordinaryCooldownWrite(LivingEntity target, int ticks, Operation<Void> original,
                                                       @Local(argsOnly = true) DamageSource source) {
        if (!OrdinaryDamage.bypassesCooldown(target, source)) original.call(target, ticks);
    }

    @Inject(method = "die", at = @At("TAIL"))
    private void combatprototype$ordinaryDeathCommitted(DamageSource source, CallbackInfo ci) {
        OrdinaryDamage.deathCommitted((LivingEntity) (Object) this, source);
    }

    @WrapOperation(method = "hurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDD)V"))
    private void combatprototype$oneDashImpulse(LivingEntity target, double strength, double x, double z, Operation<Void> original,
                                                 @Local(argsOnly = true) DamageSource source) {
        // The dash applies its normal punch impulse once after a confirmed hit, without a wall bonus.
        if (!PhaseDashManager.permitsDamage(source, target))
            dev.combatprototype.defense.AxeImpact.knockback(target, source, () -> original.call(target, strength, x, z));
    }

    @WrapOperation(method = "hurt", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;checkTotemDeathProtection(Lnet/minecraft/world/damagesource/DamageSource;)Z"))
    private boolean combatprototype$lethalProtection(LivingEntity target, DamageSource source, Operation<Boolean> original) {
        return LethalDamage.tryNativeProtection(target, source, () -> original.call(target, source));
    }

    @WrapOperation(method = "hurt", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;die(Lnet/minecraft/world/damagesource/DamageSource;)V"))
    private void combatprototype$commitLethalDamage(LivingEntity target, DamageSource source, Operation<Void> original) {
        LethalDamage.commitNativeDeath(target, source, () -> original.call(target, source));
    }

    @org.spongepowered.asm.mixin.injection.Inject(method = "hurt", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;broadcastDamageEvent(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;)V"))
    private void combatprototype$rememberFeedback(DamageSource source, float amount, org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> ci) {
        dev.combatprototype.attack.CombatHitScope.onVanillaFeedback((LivingEntity)(Object)this, source);
    }

    @WrapMethod(method = "hurt")
    private boolean combatprototype$journalDamage(DamageSource source, float amount, Operation<Boolean> original) {
        LivingEntity target = (LivingEntity) (Object) this;
        if (target.level().isClientSide) return original.call(source, amount);
        if (!OrdinaryDamage.enterNativeHurt(target, source)) return false;
        var attempt = ParryDamageHistory.enter(target, source);
        var spare = SpareDamage.enterHurt(target, source);
        boolean completed = false;
        try {
            boolean result = original.call(source, amount);
            completed = true;
            return result;
        } finally {
            try {
                SpareDamage.exitHurt(spare);
                ParryDamageHistory.exit(attempt, completed);
            } finally {
                OrdinaryDamage.exitNativeHurt(target, source);
            }
        }
    }
}
