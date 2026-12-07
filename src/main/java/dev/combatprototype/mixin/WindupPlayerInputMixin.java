package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.state.ChargeKind;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Enforce the committed phase at native input entry points, on the server thread. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class WindupPlayerInputMixin {
    @Shadow public ServerPlayer player;

    @WrapOperation(method = "handleInteract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/game/ServerboundInteractPacket;dispatch(Lnet/minecraft/network/protocol/game/ServerboundInteractPacket$Handler;)V"))
    private void combatprototype$gateNativeAttack(ServerboundInteractPacket packet, ServerboundInteractPacket.Handler handler,
                                                   Operation<Void> original) {
        ChargeKind kind = WeaponClassifier.classify(player.getMainHandItem());
        boolean committed = AttackWindup.committed(player);
        boolean trial = dev.combatprototype.defense.AxeWindup.ownsInput(player);
        if (committed || kind == ChargeKind.PUNCH || kind == ChargeKind.SWORD || trial) {
            original.call(packet, new ServerboundInteractPacket.Handler() {
                @Override public void onInteraction(InteractionHand hand) {
                    if (!committed) handler.onInteraction(hand);
                }
                @Override public void onInteraction(InteractionHand hand, Vec3 pos) {
                    if (!committed) handler.onInteraction(hand, pos);
                }
                @Override public void onAttack() {
                    if (trial && !committed) dev.combatprototype.defense.AxeWindup.begin(player,packet.getTarget(player.serverLevel()),handler::onAttack);
                    // A recognized punch/sword already owns its server charge/release token.
                }
            });
        } else original.call(packet, handler);
    }

    @Inject(method = "handlePlayerAction", at = @At("HEAD"), cancellable = true)
    private void combatprototype$gateHandAction(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        PacketUtils.ensureRunningOnSameThread(packet, (ServerGamePacketListenerImpl) (Object) this, player.serverLevel());
        switch (packet.getAction()) {
            case SWAP_ITEM_WITH_OFFHAND, DROP_ITEM, DROP_ALL_ITEMS -> combatprototype$rejectInventoryWrite(ci);
            default -> { }
        }
    }

    @Inject(method = "handlePickItem", at = @At("HEAD"), cancellable = true)
    private void combatprototype$gatePickItem(ServerboundPickItemPacket packet, CallbackInfo ci) {
        PacketUtils.ensureRunningOnSameThread(packet, (ServerGamePacketListenerImpl) (Object) this, player.serverLevel());
        combatprototype$rejectInventoryWrite(ci);
    }

    @Inject(method = "handleContainerClick", at = @At("HEAD"), cancellable = true)
    private void combatprototype$gateInventoryClick(ServerboundContainerClickPacket packet, CallbackInfo ci) {
        PacketUtils.ensureRunningOnSameThread(packet, (ServerGamePacketListenerImpl) (Object) this, player.serverLevel());
        combatprototype$rejectInventoryWrite(ci);
    }

    @Inject(method = "handleSetCreativeModeSlot", at = @At("HEAD"), cancellable = true)
    private void combatprototype$gateCreativeSlot(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
        PacketUtils.ensureRunningOnSameThread(packet, (ServerGamePacketListenerImpl) (Object) this, player.serverLevel());
        combatprototype$rejectInventoryWrite(ci);
    }

    @Unique private void combatprototype$rejectInventoryWrite(CallbackInfo ci) {
        if (AttackWindup.committed(player)) {
            player.containerMenu.sendAllDataToRemote();
            ci.cancel();
        }
    }
}
