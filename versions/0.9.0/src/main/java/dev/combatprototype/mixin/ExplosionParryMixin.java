package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.defense.ParryImpactGuard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Explosion.class)
abstract class ExplosionParryMixin {
    @WrapOperation(method = "explode", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void combatprototype$measureExplosionImpulse(Entity target, Vec3 velocity, Operation<Void> original) {
        Vec3 before = target.getDeltaMovement();
        original.call(target, velocity);
        if (target instanceof ServerPlayer player)
            ParryDamageHistory.appendVelocity(player, ((ExplosionSourceAccess) this).combatprototype$damageSource(), this, before, target.getDeltaMovement());
    }
    @WrapMethod(method = "explode")
    private void combatprototype$explosionIdentity(Operation<Void> original) {
        Explosion explosion = (Explosion) (Object) this;
        ParryImpactGuard.enterExplosion(explosion);
        try { original.call(); } finally { ParryImpactGuard.exitExplosion(explosion); }
    }
}
