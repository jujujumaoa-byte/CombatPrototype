package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.defense.ParryEligibilityHistory;
import dev.combatprototype.input.DerivedActions;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** The original handler writes Inventory.selected directly; observe only on its actual server thread. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class CarriedItemParryEligibilityMixin {
    @Shadow public ServerPlayer player;

    @WrapMethod(method = "handleSetCarriedItem")
    private void combatprototype$observeSelectedSlot(ServerboundSetCarriedItemPacket packet, Operation<Void> original) {
        var listener = (ServerGamePacketListenerImpl) (Object) this;
        PacketUtils.ensureRunningOnSameThread(packet, listener, player.serverLevel());
        if (AttackWindup.committed(player) && packet.getSlot() != player.getInventory().selected) {
            listener.send(new ClientboundSetCarriedItemPacket(player.getInventory().selected));
            return;
        }
        ParryEligibilityHistory.observe(player);
        try { original.call(packet); }
        finally {
            ParryEligibilityHistory.observe(player);
            DerivedActions.checkEquipment(player);
        }
    }
}
