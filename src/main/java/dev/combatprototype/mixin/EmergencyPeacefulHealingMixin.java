package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.playerrage.EmergencyHealth;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Player.class)
abstract class EmergencyPeacefulHealingMixin {
    @WrapOperation(method = "aiStep", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;getHealth()F", ordinal = 0))
    private float combatprototype$peacefulHealingHealth(Player player, Operation<Float> original) {
        float health = original.call(player);
        return player instanceof ServerPlayer serverPlayer ? EmergencyHealth.healthForTreatment(serverPlayer, health) : health;
    }
}
