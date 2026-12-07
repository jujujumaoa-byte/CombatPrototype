package dev.combatprototype.mixin;

import dev.combatprototype.defense.ParryEligibilityHistory;
import dev.combatprototype.input.DerivedActions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Detect a transient tool hand even if it is restored before LivingEquipmentChangeEvent's tick. */
@Mixin(Player.class)
abstract class PlayerParryEligibilityMixin {
    @Inject(method = "setItemSlot", at = {@At("HEAD"), @At("RETURN")})
    private void combatprototype$observeHandWrite(EquipmentSlot slot, ItemStack stack, CallbackInfo ci) {
        if (slot == EquipmentSlot.MAINHAND && (Object) this instanceof ServerPlayer player) {
            ParryEligibilityHistory.observe(player);
            DerivedActions.checkEquipment(player);
        }
    }
}
