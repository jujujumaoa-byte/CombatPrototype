package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.combatprototype.client.ClientAxeDefense;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class ClientAxeUseMixin {
    @WrapMethod(method = "startUseItem")
    private void combatprototype$finishNativeAttempt(Operation<Void> original) {
        try {
            original.call();
        } finally {
            ClientAxeDefense.afterNativeAttempt();
        }
    }

    @Inject(method = "startUseItem", at = @At("TAIL"))
    private void combatprototype$axeAfterNativePass(CallbackInfo callback) {
        ClientAxeDefense.afterNativePass();
    }
}
