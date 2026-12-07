package dev.combatprototype.mixin;

import dev.combatprototype.client.ClientDerivedSkills;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class ClientDerivedFocusMixin {
    @Inject(method = "setWindowActive", at = @At("TAIL"))
    private void combatprototype$cancelDerivedInputsOnBlur(boolean active, CallbackInfo ci) {
        if (!active) ClientDerivedSkills.cancelPendingInputs();
    }
}
