package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.threat.VanillaArrowThreats;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractArrow.class)
abstract class VanillaArrowThreatMixin {
    @Unique private VanillaArrowThreats.Flight combatprototype$threatFlight;
    @Unique private boolean combatprototype$nativeThreatBlock;

    @WrapMethod(method = "tick")
    private void combatprototype$finishThreatFlight(Operation<Void> original) {
        combatprototype$nativeThreatBlock = false;
        original.call();
        VanillaArrowThreats.finish((AbstractArrow) (Object) this, combatprototype$threatFlight);
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"))
    private BlockHitResult combatprototype$captureNativeWall(Level level, ClipContext sweep, Operation<BlockHitResult> original) {
        BlockHitResult hit = original.call(level, sweep);
        combatprototype$nativeThreatBlock = hit.getType() != HitResult.Type.MISS;
        return hit;
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/projectile/AbstractArrow;findHitEntity(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/EntityHitResult;"))
    private EntityHitResult combatprototype$captureNativeSweep(AbstractArrow arrow, Vec3 from, Vec3 to,
                                                              Operation<EntityHitResult> original) {
        EntityHitResult hit = original.call(arrow, from, to);
        combatprototype$threatFlight = VanillaArrowThreats.capture(arrow, combatprototype$threatFlight, from, to, hit,
                combatprototype$nativeThreatBlock);
        return hit;
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/event/EventHooks;onProjectileImpact(Lnet/minecraft/world/entity/projectile/Projectile;Lnet/minecraft/world/phys/HitResult;)Z"))
    private boolean combatprototype$captureCanceledImpact(Projectile projectile, HitResult hit, Operation<Boolean> original) {
        boolean canceled = original.call(projectile, hit);
        if (canceled) VanillaArrowThreats.impactCanceled(combatprototype$threatFlight);
        return canceled;
    }

    @WrapOperation(method = "onHitEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private boolean combatprototype$arrowThreatHurt(Entity target, DamageSource source, float amount, Operation<Boolean> original) {
        return VanillaArrowThreats.hurt((AbstractArrow) (Object) this, combatprototype$threatFlight, target, source,
                () -> original.call(target, source, amount));
    }
}
