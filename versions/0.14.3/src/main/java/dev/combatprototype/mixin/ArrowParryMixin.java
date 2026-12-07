package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.defense.ParryImpactGuard;
import dev.combatprototype.defense.ParryDamageHistory;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractArrow.class)
abstract class ArrowParryMixin {
    @WrapMethod(method = "doKnockback")
    private void combatprototype$measureArrowImpulse(LivingEntity target, DamageSource source, Operation<Void> original) {
        if (dev.combatprototype.defense.SusanooManager.shieldsKnockback(target)
                || ParryImpactGuard.suppressArrowImpulse((AbstractArrow) (Object) this, target)) return;
        var before = target.getDeltaMovement();
        original.call(target, source);
        if (target instanceof ServerPlayer player)
            ParryDamageHistory.appendVelocity(player, source, this, before, target.getDeltaMovement());
    }
    @WrapOperation(method = "doKnockback", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;push(DDD)V"))
    private void combatprototype$filterArrowPush(LivingEntity target, double x, double y, double z, Operation<Void> original,
                        @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) DamageSource source) {
        var delta = dev.combatprototype.defense.AxeImpact.additive(target, source, x, y, z);
        if (delta.lengthSqr() > 0) original.call(target, delta.x, delta.y, delta.z);
    }

    @WrapMethod(method = "onHitEntity")
    private void combatprototype$arrowParryScope(EntityHitResult hit, Operation<Void> original) {
        AbstractArrow arrow = (AbstractArrow) (Object) this;
        if (arrow.level().isClientSide) { original.call(hit); return; }
        var attempt = ParryImpactGuard.enterArrow(arrow, hit.getEntity());
        try { original.call(hit); } finally { ParryImpactGuard.exitArrow(attempt); }
    }

    @WrapOperation(method = "onHitEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;setRemainingFireTicks(I)V"))
    private void combatprototype$keepParryFireCleanup(Entity target, int oldFireTicks, Operation<Void> original) {
        // Skip only the caller's rollback of fire cached before this successful arrow parry.
        // Clearing fire again at method end would erase new fire from a different nested attack.
        if (!ParryImpactGuard.suppressArrowFireRestore((AbstractArrow) (Object) this, target))
            original.call(target, oldFireTicks);
    }
}
