package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.playerrage.EmergencyHealth;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FoodData.class)
abstract class EmergencyFoodDataMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;isHurt()Z"), require = 2)
    private boolean combatprototype$hasVirtualHungerHealingNeed(Player player, Operation<Boolean> original) {
        if (player instanceof ServerPlayer serverPlayer) {
            float actual = player.getHealth();
            float virtualHp = EmergencyHealth.healthForTreatment(serverPlayer, actual);
            if (virtualHp != actual) return virtualHp > 0.0F && virtualHp < player.getMaxHealth();
        }
        return original.call(player);
    }
}
