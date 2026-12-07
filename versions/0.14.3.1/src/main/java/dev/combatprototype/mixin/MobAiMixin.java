package dev.combatprototype.mixin;

import dev.combatprototype.control.StunManager;
import dev.combatprototype.control.EntityFreezeManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stops vanilla goals, brains, navigation and controls without cancelling physics or damage/death ticking. */
@Mixin(Mob.class)
abstract class MobAiMixin {
    @Inject(method = "serverAiStep", at = @At("HEAD"), cancellable = true)
    private void combatprototype$stopAutonomousAi(CallbackInfo ci) {
        if (StunManager.isStunned((Entity) (Object) this) || EntityFreezeManager.isFrozen((Entity)(Object)this)) ci.cancel();
    }
}
