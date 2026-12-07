package dev.combatprototype.mixin;

import dev.combatprototype.control.EntityFreezeManager;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FishingHook.class)
abstract class FishingTimeStopMixin {
    @Inject(method = "retrieve", at = @At("HEAD"), cancellable = true)
    private void combatprototype$holdFrozenBobber(ItemStack rod, CallbackInfoReturnable<Integer> cir) {
        var hook = (FishingHook)(Object)this;
        if (!hook.level().isClientSide && EntityFreezeManager.isFrozen(hook)) cir.setReturnValue(0);
    }
}
