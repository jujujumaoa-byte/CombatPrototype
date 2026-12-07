package dev.combatprototype.mixin;

import dev.combatprototype.defense.ParryEligibilityHistory;
import dev.combatprototype.input.DerivedActions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Standard container writes and native selection helpers can bypass Player.setItemSlot. */
@Mixin(Inventory.class)
abstract class InventoryParryEligibilityMixin {
    @Shadow @Final public Player player;

    @Inject(method = {"setItem", "setPickedItem", "pickSlot", "swapPaint", "replaceWith", "clearContent", "setChanged"},
            at = {@At("HEAD"), @At("RETURN")})
    private void combatprototype$observeInventoryWrite(CallbackInfo ci) {
        if (player instanceof ServerPlayer serverPlayer) {
            ParryEligibilityHistory.observe(serverPlayer);
            DerivedActions.checkEquipment(serverPlayer);
        }
    }
}
