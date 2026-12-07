package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.combatprototype.attack.FistKnockback;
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
        // The pinned NeoForge incoming-cancel branch returns before its usual container pop.
        damageContainers.remove(damage);
        return true;
    }

    @WrapOperation(method = "hurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDD)V"))
    private void combatprototype$oneDashImpulse(LivingEntity target, double strength, double x, double z, Operation<Void> original,
                                                 @Local(argsOnly = true) DamageSource source) {
        // The dash applies its normal punch impulse once after a confirmed hit, without a wall bonus.
        if (PhaseDashManager.permitsDamage(source, target)) return;
        if (FistKnockback.ownsNativeHurtImpulse(target, source)) {
            FistKnockback.apply(target, () -> original.call(target, strength, x, z));
        } else {
            original.call(target, strength, x, z);
        }
    }

    @WrapMethod(method = "hurt")
    private boolean combatprototype$journalDamage(DamageSource source, float amount, Operation<Boolean> original) {
        LivingEntity target = (LivingEntity) (Object) this;
        if (target.level().isClientSide) return original.call(source, amount);
        var attempt = ParryDamageHistory.enter(target, source);
        var fist = FistKnockback.enterHurt(target, source);
        var spare = SpareDamage.enterHurt(target, source);
        boolean completed = false;
        try {
            boolean result = original.call(source, amount);
            completed = true;
            return result;
        } finally {
            SpareDamage.exitHurt(spare);
            FistKnockback.exitHurt(fist);
            ParryDamageHistory.exit(attempt, completed);
        }
    }
}
