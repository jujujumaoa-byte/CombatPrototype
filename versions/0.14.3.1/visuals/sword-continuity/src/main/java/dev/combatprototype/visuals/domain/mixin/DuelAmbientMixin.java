package dev.combatprototype.visuals.domain.mixin;

import dev.combatprototype.visuals.client.DuelCrossbow;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SoundEngine.class)
abstract class DuelAmbientMixin {
    @Inject(method="calculateVolume(FLnet/minecraft/sounds/SoundSource;)F",at=@At("RETURN"),cancellable=true)
    private void combatprototype$duelAmbient(float raw, SoundSource source, CallbackInfoReturnable<Float> result) {
        if (source==SoundSource.AMBIENT || source==SoundSource.WEATHER) {
            result.setReturnValue(result.getReturnValue()*DuelCrossbow.ambientGain());
        }
    }
}
