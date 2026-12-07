package dev.combatprototype.mixin;

import dev.combatprototype.playerrage.PlayerRageKnockback;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerCommonPacketListenerImpl.class)
abstract class PlayerRageMotionPacketMixin {
    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V",
            at = @At("RETURN"))
    private void combatprototype$observeSentMotion(Packet<?> packet, PacketSendListener listener, CallbackInfo ci) {
        if ((Object) this instanceof ServerGamePacketListenerImpl connection
                && packet instanceof ClientboundSetEntityMotionPacket motion && motion.getId() == connection.player.getId()) {
            PlayerRageKnockback.sentMotion(connection.player, motion);
        }
    }
}
