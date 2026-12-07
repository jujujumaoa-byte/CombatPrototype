package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.threat.IgnisThreats;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = IgnisThreats.ENTITY_CLASS, remap = false)
abstract class IgnisThreatMixin {
    @Unique private IgnisThreats.Tracker combatprototype$ignisTracker;
    @Unique private IgnisThreats.Impact combatprototype$ignisImpact;

    @Inject(method = "aiStep()V", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lcom/github/L_Ender/cataclysm/entity/AnimationMonster/BossMonsters/LLibrary_Boss_Monster;aiStep()V"))
    private void combatprototype$observeIgnisFrame(CallbackInfo ci) {
        Mob boss = (Mob) (Object) this;
        if (!(boss.level() instanceof ServerLevel)) return;
        if (combatprototype$ignisTracker == null) combatprototype$ignisTracker = new IgnisThreats.Tracker();
        combatprototype$ignisTracker.observe(boss);
    }

    @WrapMethod(method = "AreaAttack(FFFFFIIIIZF)V")
    private void combatprototype$observeIgnisArea(float reach, float height, float angle, float attackScale,
                                                     float healthScale, int shieldTicks, int fireSeconds, int brandTicks,
                                                     int heal, boolean combo, float launch, Operation<Void> original) {
        Mob boss = (Mob) (Object) this;
        IgnisThreats.Impact previous = combatprototype$ignisImpact;
        IgnisThreats.Impact impact = combatprototype$ignisTracker == null ? null
                : combatprototype$ignisTracker.beginImpact(boss, reach, height, angle, attackScale, healthScale,
                        shieldTicks, fireSeconds, brandTicks, heal, combo, launch);
        combatprototype$ignisImpact = impact;
        try {
            original.call(reach, height, angle, attackScale, healthScale, shieldTicks, fireSeconds, brandTicks, heal, combo, launch);
            if (impact != null) impact.finish();
        } finally {
            combatprototype$ignisImpact = previous;
        }
    }

    @WrapOperation(method = "AreaAttack(FFFFFIIIIZF)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private boolean combatprototype$observeIgnisHurt(LivingEntity victim, DamageSource source, float amount,
                                                    Operation<Boolean> original) {
        return combatprototype$ignisImpact == null ? original.call(victim, source, amount)
                : combatprototype$ignisImpact.hurt(victim, source, amount, () -> original.call(victim, source, amount));
    }
}
