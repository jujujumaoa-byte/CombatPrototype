package dev.combatprototype.mixin;

import dev.combatprototype.control.EntityFreezeManager;
import net.minecraft.world.entity.item.PrimedTnt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PrimedTnt.class)
abstract class TntTimeStopMixin {
    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/item/PrimedTnt;getFuse()I"), cancellable = true)
    private void combatprototype$pauseFuseOnEntry(CallbackInfo ci) {
        if (EntityFreezeManager.isFrozen((PrimedTnt)(Object)this)) ci.cancel();
    }
}
