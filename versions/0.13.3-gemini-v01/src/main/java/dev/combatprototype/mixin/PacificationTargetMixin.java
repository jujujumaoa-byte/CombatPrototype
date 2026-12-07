package dev.combatprototype.mixin;

import dev.combatprototype.defense.Pacification;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.targeting.TargetingConditions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(TargetingConditions.class)
abstract class PacificationTargetMixin {
    @Shadow @Final private boolean isCombat;
    @Inject(method = "test", at = @At("HEAD"), cancellable = true)
    private void combatprototype$ignorePacifier(LivingEntity attacker, LivingEntity target, CallbackInfoReturnable<Boolean> callback) {
        if (isCombat && Pacification.preventsTarget(attacker, target)) callback.setReturnValue(false);
    }
}
