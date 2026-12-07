package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.input.ServerInputArbiter;
import dev.combatprototype.network.NativeUseInputPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sees the result of vanilla's validated use calls, including NeoForge event decisions. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerUseInputMixin {
    @Shadow public ServerPlayer player;

    @WrapOperation(method = "handleUseItemOn", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/level/ServerPlayerGameMode;useItemOn(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult combatprototype$blockUseResult(ServerPlayerGameMode mode, ServerPlayer actor, Level level,
                                                              ItemStack stack, InteractionHand hand, BlockHitResult hit,
                                                              Operation<InteractionResult> original) {
        if (ServerInputArbiter.nativeTerminal(actor)) return InteractionResult.PASS;
        var result = original.call(mode, actor, level, stack, hand, hit);
        ServerInputArbiter.targetResult(actor, NativeUseInputPayload.BLOCK, hit.getBlockPos().asLong(), result);
        return result;
    }

    @WrapOperation(method = "handleUseItem", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/level/ServerPlayerGameMode;useItem(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult combatprototype$itemUseResult(ServerPlayerGameMode mode, ServerPlayer actor, Level level,
                                                             ItemStack stack, InteractionHand hand,
                                                             Operation<InteractionResult> original) {
        if (ServerInputArbiter.nativeTerminal(actor)) return InteractionResult.PASS;
        var result = original.call(mode, actor, level, stack, hand);
        ServerInputArbiter.itemResult(actor, hand, result);
        return result;
    }

    @Inject(method = {"handleSetCarriedItem", "handlePlayerAction"}, at = @At("RETURN"))
    private void combatprototype$equipmentContextChanged(CallbackInfo callback) {
        ServerInputArbiter.checkContext(player);
    }
}
