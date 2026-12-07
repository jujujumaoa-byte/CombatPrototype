package dev.combatprototype.mixin;

import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.defense.TimeStopOrdinaryAttack;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Native packets have no release edge. Keep their targeted clicks behind the same server delay. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class TimeStopOrdinaryInputMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "handleInteract", at = @At("HEAD"), cancellable = true)
    private void combatprototype$deferNativeAttack(ServerboundInteractPacket packet, CallbackInfo ci) {
        var listener = (ServerGamePacketListenerImpl) (Object) this;
        PacketUtils.ensureRunningOnSameThread(packet, listener, player.serverLevel());
        if (!TimeStopManager.isOwnerActive(player)) return;
        packet.dispatch(new ServerboundInteractPacket.Handler() {
            @Override public void onInteraction(InteractionHand hand) {}
            @Override public void onInteraction(InteractionHand hand, Vec3 hit) {}
            @Override public void onAttack() {
                ci.cancel();
                player.resetLastActionTime();
                player.setShiftKeyDown(packet.isUsingSecondaryAction());
                var target = packet.getTarget(player.serverLevel());
                if (target != null && target != player
                        && player.serverLevel().getWorldBorder().isWithinBounds(target.blockPosition())
                        && player.getMainHandItem().isItemEnabled(player.serverLevel().enabledFeatures()))
                    TimeStopOrdinaryAttack.defer(player, 0, target.getId());
            }
        });
    }

    @Inject(method = "handleAnimate", at = @At("HEAD"), cancellable = true)
    private void combatprototype$deferNativeSwing(ServerboundSwingPacket packet, CallbackInfo ci) {
        PacketUtils.ensureRunningOnSameThread(packet, (ServerGamePacketListenerImpl) (Object) this, player.serverLevel());
        if (packet.getHand() == InteractionHand.MAIN_HAND && TimeStopOrdinaryAttack.isWaiting(player)) ci.cancel();
    }
}
