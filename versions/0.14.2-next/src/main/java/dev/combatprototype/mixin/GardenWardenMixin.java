package dev.combatprototype.mixin;

import dev.combatprototype.defense.DomainSkills;
import dev.combatprototype.defense.Pacification;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.warden.Warden;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Warden.class)
abstract class GardenWardenMixin {
    @Inject(method = "canTargetEntity", at = @At("HEAD"), cancellable = true)
    private void combatprototype$targetLock(Entity target, CallbackInfoReturnable<Boolean> callback) {
        Warden warden = (Warden) (Object) this;
        if (warden.level().isClientSide) return;
        if (DomainSkills.isGardenWarden(warden)) callback.setReturnValue(DomainSkills.canWardenTarget(warden, target));
        else if (target != null && DomainSkills.gardenOpponent(warden) == target) callback.setReturnValue(true);
        else if (Pacification.preventsTarget(warden, target)) callback.setReturnValue(false);
    }
    @Inject(method = "setAttackTarget", at = @At("HEAD"), cancellable = true)
    private void combatprototype$lockAttackTarget(LivingEntity target, CallbackInfo callback) {
        Warden warden = (Warden) (Object) this;
        if (DomainSkills.isGardenWarden(warden) && !DomainSkills.canWardenTarget(warden, target)
                || Pacification.preventsTarget(warden, target)) callback.cancel();
    }
}
