package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.TimeStopFlight;
import dev.combatprototype.defense.TimeStopManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Do not cancel the world entity caller: tracking and the passenger traversal remain alive. */
@Mixin(ServerLevel.class)
abstract class ServerFreezeTickMixin {
    @Inject(method = "tickNonPassenger", at = @At("HEAD"))
    private void combatprototype$catchNewProjectiles(Entity entity, CallbackInfo ci) {
        // The server increments Entity.tickCount before its public Pre event. Capture before even
        // that increment, once the world has indexed the full, initialized spawn.
        if (TimeStopFlight.supported(entity)) TimeStopManager.observe(entity);
    }
    @WrapOperation(method = "tickNonPassenger", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;tick()V"))
    private void combatprototype$pauseNonLivingTick(Entity entity, Operation<Void> original) {
        EntityFreezeManager.enforce(entity);
        if (!EntityFreezeManager.pauseNonLivingSimulation(entity)) TimeStopFlight.tick(entity, () -> original.call(entity));
        EntityFreezeManager.enforce(entity);
    }
    @WrapOperation(method = "tickPassenger", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;rideTick()V"))
    private void combatprototype$pausePassengerSimulation(Entity entity, Operation<Void> original) {
        if (EntityFreezeManager.isFrozen(entity)) {
            EntityFreezeManager.enforce(entity);
            // Living passengers retain the non-riding living tick (equipment, damage/death eligibility).
            if (entity instanceof net.minecraft.world.entity.LivingEntity) entity.tick();
        } else original.call(entity);
        EntityFreezeManager.enforce(entity);
    }
}
