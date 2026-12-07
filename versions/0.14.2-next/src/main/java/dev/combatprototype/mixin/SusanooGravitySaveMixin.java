package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.defense.GrabOwnership;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Entity.class)
abstract class SusanooGravitySaveMixin {
    @WrapOperation(method = "saveWithoutId", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;isNoGravity()Z"))
    private boolean combatprototype$saveGravityBeforeTheHold(Entity entity, Operation<Boolean> original) {
        return GrabOwnership.savedNoGravity(entity, original.call(entity));
    }
}
