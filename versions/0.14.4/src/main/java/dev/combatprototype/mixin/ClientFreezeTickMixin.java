package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.control.EntityFreezeManager;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClientLevel.class)
abstract class ClientFreezeTickMixin {
    @WrapOperation(method = "tickNonPassenger", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;tick()V"))
    private void combatprototype$pauseFrozenVisualMotion(Entity entity, Operation<Void> original) {
        EntityFreezeManager.enforce(entity);
        if (!EntityFreezeManager.pauseNonLivingSimulation(entity)) original.call(entity);
        EntityFreezeManager.enforce(entity);
    }
    @WrapOperation(method = "tickPassenger", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;rideTick()V"))
    private void combatprototype$pauseFrozenPassenger(Entity entity, Operation<Void> original) {
        EntityFreezeManager.enforce(entity);
        if (!EntityFreezeManager.isFrozen(entity)) original.call(entity);
        else if (entity instanceof net.minecraft.world.entity.LivingEntity) entity.tick();
        EntityFreezeManager.enforce(entity);
    }
}
