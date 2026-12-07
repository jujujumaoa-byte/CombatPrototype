package dev.combatprototype.mixin;

import dev.combatprototype.control.EntityFreezeManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Creeper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Creeper's ignition timer runs before its superclass living tick. */
@Mixin(Creeper.class)
abstract class CreeperFreezeMixin {
    @Inject(method = "getSwellDir", at = @At("HEAD"), cancellable = true)
    private void combatprototype$pauseIgnition(CallbackInfoReturnable<Integer> cir) {
        if (EntityFreezeManager.isFrozen((Entity)(Object)this)) cir.setReturnValue(0);
    }
}
