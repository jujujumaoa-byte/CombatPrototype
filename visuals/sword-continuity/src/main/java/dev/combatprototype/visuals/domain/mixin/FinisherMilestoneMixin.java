package dev.combatprototype.visuals.domain.mixin;

import dev.combatprototype.client.ClientFinisherTimelineEvent;
import dev.combatprototype.visuals.client.ExpansionEffects;
import dev.combatprototype.visuals.client.FinisherDance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ExpansionEffects.class, remap = false)
abstract class FinisherMilestoneMixin {
    @Inject(method = "finisher", at = @At("HEAD"), cancellable = true)
    private static void combatprototype$finisher(ClientFinisherTimelineEvent event, CallbackInfo ci) {
        FinisherDance.receive(event.data());
        ci.cancel();
    }
}