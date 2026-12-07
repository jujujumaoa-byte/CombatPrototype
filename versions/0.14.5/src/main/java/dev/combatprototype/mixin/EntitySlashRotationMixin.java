package dev.combatprototype.mixin;

import dev.combatprototype.client.ClientSlashState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Loaded only on the physical client. Keeps vanilla pitch, smoothing and sensitivity handling. */
@Mixin(Entity.class)
abstract class EntitySlashRotationMixin {
    @ModifyVariable(method = "turn", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private double combatprototype$limitSlashYaw(double rawYaw) {
        return ClientSlashState.clampRawYaw((Entity) (Object) this, rawYaw);
    }

    @Inject(method = "turn", at = @At("RETURN"))
    private void combatprototype$sendSlashAim(double yaw, double pitch, CallbackInfo ci) {
        ClientSlashState.afterTurn((Entity) (Object) this);
    }
}
