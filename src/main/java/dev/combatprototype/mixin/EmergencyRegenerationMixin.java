package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.playerrage.EmergencyHealth;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.world.effect.RegenerationMobEffect")
abstract class EmergencyRegenerationMixin {
    @WrapOperation(method = "applyEffectTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;getHealth()F"))
    private float combatprototype$regenerationHealth(LivingEntity entity, Operation<Float> original) {
        float health = original.call(entity);
        return entity instanceof ServerPlayer player ? EmergencyHealth.healthForTreatment(player, health) : health;
    }
}
