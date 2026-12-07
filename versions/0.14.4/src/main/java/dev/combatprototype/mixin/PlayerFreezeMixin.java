package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.control.EntityFreezeManager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.ItemCooldowns;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Player connection, menus, health synchronization and ServerPlayer.tick remain operational. */
@Mixin(Player.class)
abstract class PlayerFreezeMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/food/FoodData;tick(Lnet/minecraft/world/entity/player/Player;)V"))
    private void combatprototype$pauseHunger(FoodData food, Player player, Operation<Void> original) {
        if (!EntityFreezeManager.isFrozen(player)) original.call(food, player);
    }
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemCooldowns;tick()V"))
    private void combatprototype$pauseItemCooldowns(ItemCooldowns cooldowns, Operation<Void> original) {
        if (!EntityFreezeManager.isFrozen((Player)(Object)this)) original.call(cooldowns);
    }
}
