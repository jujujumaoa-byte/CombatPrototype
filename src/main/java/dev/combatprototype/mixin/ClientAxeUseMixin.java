package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.client.CombatInputHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class ClientAxeUseMixin {
    @Inject(method = "startUseItem", at = @At("TAIL"))
    private void combatprototype$afterNativePass(CallbackInfo callback) {
        CombatInputHandler.nativeProbePassed();
    }

    @WrapOperation(method = "startUseItem", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;useItem(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult combatprototype$deferShieldUse(MultiPlayerGameMode gameMode, Player player,
                                                              InteractionHand hand, Operation<InteractionResult> original) {
        if (hand == InteractionHand.OFF_HAND && CombatInputHandler.probingShieldUse()) return InteractionResult.PASS;
        return original.call(gameMode, player, hand);
    }

    @Inject(method = "setWindowActive", at = @At("RETURN"))
    private void combatprototype$windowFocusChanged(boolean active, CallbackInfo callback) {
        CombatInputHandler.clientContextChanged(active ? "window_focus_gained" : "window_focus_lost");
    }

    @Inject(method = "setScreen", at = @At("RETURN"))
    private void combatprototype$screenChanged(Screen screen, CallbackInfo callback) {
        CombatInputHandler.clientContextChanged("screen_changed");
    }
}
