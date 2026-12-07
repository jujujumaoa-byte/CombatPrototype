package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.combatprototype.attack.SpareDamage;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.defense.PhaseDashManager;
import java.util.Stack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
abstract class ParryDamageCaptureMixin {
    @Shadow protected Stack<DamageContainer> damageContainers;

    @WrapOperation(method = "hurt", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/common/CommonHooks;onEntityIncomingDamage(Lnet/minecraft/world/entity/LivingEntity;Lnet/neoforged/neoforge/common/damagesource/DamageContainer;)Z"))
    private boolean combatprototype$axeDefense(LivingEntity target, DamageContainer damage, Operation<Boolean> original) {
        if (original.call(target, damage)) return true;
        if (!(target instanceof ServerPlayer player) || !AxeDefense.defendFirst(player, damage)) return false;
        dev.combatprototype.attack.CombatHitScope.onDefense(target, damage.getSource());
        // The pinned NeoForge incoming-cancel branch returns before its usual container pop.
        damageContainers.remove(damage);
        return true;
    }

    @WrapOperation(method = "hurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDD)V"))
    private void combatprototype$oneDashImpulse(LivingEntity target, double strength, double x, double z, Operation<Void> original,
                                                 @Local(argsOnly = true) DamageSource source) {
        // The dash applies its normal punch impulse once after a confirmed hit, without a wall bonus.
        if (!PhaseDashManager.permitsDamage(source, target))
            dev.combatprototype.defense.AxeImpact.knockback(target, source, () -> original.call(target, strength, x, z));
    }

    @org.spongepowered.asm.mixin.injection.Inject(method = "checkTotemDeathProtection", at = @At("HEAD"))
    private void combatprototype$lethalComponent(DamageSource source, org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> ci) {
        // A lethal first component cannot be followed by a second attack, even if a mod saves the target.
        dev.combatprototype.attack.CombatHitScope.onLethal((LivingEntity)(Object)this, source);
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
        var attempt = ParryDamageHistory.enter(target, source);
        var spare = SpareDamage.enterHurt(target, source);
        boolean completed = false;
        try {
            boolean result = original.call(source, amount);
            completed = true;
            return result;
        } finally {
            SpareDamage.exitHurt(spare);
            ParryDamageHistory.exit(attempt, completed);
        }
    }
}
