package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.combatprototype.defense.ParryImpactGuard;
import dev.combatprototype.defense.DefenseProtection;
import dev.combatprototype.defense.ParryManager;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Platform-provided MixinExtras keeps the exact damage scope correct across all returns/exceptions. */
@Mixin(LivingEntity.class)
abstract class LivingEntityParryMixin {
    // NeoForge fires the cancellable LivingDeathEvent before this write. Credit only the accepted
    // death, after the vanilla !dead guard, so canceled or repeated events cannot give refunds.
    @Inject(method = "die", at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/LivingEntity;dead:Z",
            opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER))
    private void combatprototype$creditConfirmedDeath(DamageSource source, CallbackInfo ci) {
        ParryManager.creditDeath((LivingEntity) (Object) this, source);
    }

    @WrapMethod(method = "hurt")
    private boolean combatprototype$parryHurtScope(DamageSource source, float amount, Operation<Boolean> original) {
        LivingEntity target = (LivingEntity) (Object) this;
        if (target.level().isClientSide) return original.call(source, amount);
        if (DefenseProtection.immuneTo(target, source)) return false;
        var attempt = ParryImpactGuard.enter(target, source);
        try {
            boolean hurt = original.call(source, amount);
            // Arrow/mob post-hit knockback and debuffs must also see this particular attack as blocked.
            return !attempt.parried() && hurt;
        } finally { ParryImpactGuard.exit(attempt); }
    }
}
