package dev.combatprototype.mixin;

import dev.combatprototype.control.StunManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Creeper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The vanilla fuse advances outside Mob.serverAiStep. Keep its remaining progress during stun. */
@Mixin(Creeper.class)
abstract class CreeperStunMixin {
    @Inject(method = "getSwellDir", at = @At("HEAD"), cancellable = true)
    private void combatprototype$pauseFuse(CallbackInfoReturnable<Integer> cir) {
        if (StunManager.isStunned((Entity) (Object) this)) cir.setReturnValue(0);
    }
}
