package dev.combatprototype.mixin;
import dev.combatprototype.defense.ParryDamageHistory;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.neoforge.network.PacketDistributor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(ServerCommonPacketListenerImpl.class)
abstract class ServerMotionPacketMixin {
    @Inject(method="send(Lnet/minecraft/network/protocol/Packet;)V",at=@At("HEAD"))
    private void combatprototype$tagOwnedMotion(Packet<?> packet,CallbackInfo ci){
        if((Object)this instanceof ServerGamePacketListenerImpl listener&&packet instanceof ClientboundSetEntityMotionPacket motion&&motion.getId()==listener.player.getId()){
            var source=ParryDamageHistory.motionSource(listener.player,motion);if(source!=null)PacketDistributor.sendToPlayer(listener.player,source);
        }
    }
}
