package dev.combatprototype.mixin;

import dev.combatprototype.control.EntityFreezeManager;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FireworkRocketEntity.class)
abstract class FireworkTimeStopMixin {
    @Inject(method = "tick", at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/projectile/FireworkRocketEntity;life:I",
            opcode = Opcodes.PUTFIELD), cancellable = true)
    private void combatprototype$pauseFlightAgeOnEntry(CallbackInfo ci) {
        if (EntityFreezeManager.isFrozen((FireworkRocketEntity)(Object)this)) ci.cancel();
    }
}
