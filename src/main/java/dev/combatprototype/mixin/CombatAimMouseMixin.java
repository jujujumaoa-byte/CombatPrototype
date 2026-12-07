package dev.combatprototype.mixin;

import dev.combatprototype.client.aim.SoftAimCamera;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MouseHandler.class, priority = 1200)
abstract class CombatAimMouseMixin {
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;

    @Inject(method = "turnPlayer", at = @At("HEAD"))
    private void combatprototype$manualCamera(double delta, CallbackInfo ci) {
        SoftAimCamera.mouse(accumulatedDX, accumulatedDY);
    }
}
