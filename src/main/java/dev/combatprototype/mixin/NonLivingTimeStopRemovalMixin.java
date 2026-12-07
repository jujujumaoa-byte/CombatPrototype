package dev.combatprototype.mixin;

import dev.combatprototype.defense.NonLivingAttackContext;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class NonLivingTimeStopRemovalMixin {
    @Inject(method = "setRemoved", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/entity/EntityInLevelCallback;onRemove(Lnet/minecraft/world/entity/Entity$RemovalReason;)V"))
    private void combatprototype$actualAttackRemoval(Entity.RemovalReason reason, CallbackInfo ci) {
        NonLivingAttackContext.removalCommitted((Entity)(Object)this, reason);
    }
}
