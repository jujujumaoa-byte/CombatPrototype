package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.defense.TimeStopManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Vehicle damage bypasses LivingDamageEvent. Observe real accumulated damage before destroy. */
@Mixin(VehicleEntity.class)
abstract class VehicleDamageTimeStopMixin {
    @WrapOperation(method = "hurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/vehicle/VehicleEntity;setDamage(F)V"))
    private void combatprototype$effectiveVehicleDamage(VehicleEntity vehicle, float damage, Operation<Void> original,
                                                         DamageSource source, float amount) {
        float before = vehicle.getDamage();
        original.call(vehicle, damage);
        ServerPlayer attacker = combatprototype$sourcePlayer(source);
        if (!vehicle.level().isClientSide && vehicle.getDamage() > before && attacker != null)
            TimeStopManager.effectiveAttack(attacker, vehicle);
    }

    @WrapOperation(method = "hurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/vehicle/VehicleEntity;discard()V"))
    private void combatprototype$creativeVehicleDestruction(VehicleEntity vehicle, Operation<Void> original,
                                                            DamageSource source, float amount) {
        // A creative hit can really discard a vehicle even with a zero damage argument.
        // Observe this final removal branch before EntityLeaveLevelEvent forgets its source.
        ServerPlayer attacker = combatprototype$sourcePlayer(source);
        if (!vehicle.level().isClientSide && !vehicle.isRemoved() && attacker != null)
            TimeStopManager.effectiveAttack(attacker, vehicle);
        original.call(vehicle);
    }

    @Unique
    private static ServerPlayer combatprototype$sourcePlayer(DamageSource source) {
        if (source.getEntity() instanceof ServerPlayer player) return player;
        // Direct melee sources supplied by adapters can omit a separate causing entity.
        return source.getEntity() == null && source.getDirectEntity() instanceof ServerPlayer player ? player : null;
    }
}
