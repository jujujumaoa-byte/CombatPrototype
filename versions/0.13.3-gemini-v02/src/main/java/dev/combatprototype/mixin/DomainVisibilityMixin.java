package dev.combatprototype.mixin;

import dev.combatprototype.defense.DomainSkills;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class DomainVisibilityMixin {
    @Inject(method = "isInvisible", at = @At("HEAD"), cancellable = true)
    private void combatprototype$domainInvisible(CallbackInfoReturnable<Boolean> callback) {
        if (DomainSkills.hidden((Entity) (Object) this)) callback.setReturnValue(true);
    }
    @Inject(method = "isCurrentlyGlowing", at = @At("HEAD"), cancellable = true)
    private void combatprototype$domainHideOutline(CallbackInfoReturnable<Boolean> callback) {
        if (DomainSkills.hidden((Entity) (Object) this)) callback.setReturnValue(false);
    }
}
