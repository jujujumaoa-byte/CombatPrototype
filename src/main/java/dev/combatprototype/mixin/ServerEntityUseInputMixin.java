package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.combatprototype.input.ServerInputArbiter;
import dev.combatprototype.network.NativeUseInputPayload;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Both normal and precise right clicks pass through the same validated entity interaction. */
@Mixin(targets = "net.minecraft.server.network.ServerGamePacketListenerImpl$1")
abstract class ServerEntityUseInputMixin {
    @Shadow(remap = false) @Final private ServerGamePacketListenerImpl this$0;
    @Shadow(remap = false) @Final private Entity val$entity;

    @Inject(method = "performInteraction", at = @At("HEAD"), cancellable = true)
    private void combatprototype$skipFinishedEntityUse(CallbackInfo callback) {
        if (ServerInputArbiter.nativeTerminal(this$0.player)) callback.cancel();
    }

    @ModifyExpressionValue(method = "performInteraction", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/network/ServerGamePacketListenerImpl$EntityInteraction;run(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult combatprototype$entityUseResult(InteractionResult result) {
        ServerInputArbiter.targetResult(this$0.player, NativeUseInputPayload.ENTITY, val$entity.getId(), result);
        return result;
    }
}
