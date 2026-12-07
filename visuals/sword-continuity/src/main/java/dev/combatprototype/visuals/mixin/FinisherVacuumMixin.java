package dev.combatprototype.visuals.mixin;

import dev.combatprototype.visuals.client.FinisherVacuum;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SoundEngine.class)
abstract class FinisherVacuumMixin {
    @Inject(method="calculateVolume(Lnet/minecraft/client/resources/sounds/SoundInstance;)F",at=@At("RETURN"),cancellable=true)
    private void combatprototype$timeStopQuiet(SoundInstance sound,CallbackInfoReturnable<Float> result){
        float gain=FinisherVacuum.gain(sound);
        if(gain<1f)result.setReturnValue(result.getReturnValue()*gain);
    }
}
