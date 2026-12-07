package dev.combatprototype.mixin;

import dev.combatprototype.defense.TimeStopFlight;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileDeflection;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Projectile.class)
abstract class ProjectileTimeStopMixin {
    @Inject(method = "hitTargetOrDeflectSelf", at = @At("HEAD"), cancellable = true)
    private void combatprototype$deferImpact(HitResult hit, CallbackInfoReturnable<ProjectileDeflection> cir) {
        if (TimeStopFlight.blocksImpact((Projectile)(Object)this, hit)) cir.setReturnValue(ProjectileDeflection.NONE);
    }
}
