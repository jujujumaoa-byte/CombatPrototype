package dev.combatprototype.mixin;

import dev.combatprototype.defense.CombatStatus;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class PhaseEntityCollisionMixin {
    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void combatprototype$noPhasePush(Entity other, CallbackInfo ci) {
        if (CombatStatus.isIntangible((Entity) (Object) this) || CombatStatus.isIntangible(other)) ci.cancel();
    }
}
