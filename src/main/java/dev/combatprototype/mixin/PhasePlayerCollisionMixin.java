package dev.combatprototype.mixin;

import dev.combatprototype.defense.CombatStatus;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
abstract class PhasePlayerCollisionMixin {
    @Inject(method = "canBeHitByProjectile", at = @At("HEAD"), cancellable = true)
    private void combatprototype$skipProjectileTarget(CallbackInfoReturnable<Boolean> cir) {
        if (CombatStatus.isIntangible((Player) (Object) this)) cir.setReturnValue(false);
    }
}
