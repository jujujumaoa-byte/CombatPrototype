package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.combatprototype.playerrage.PlayerRageKnockback;
import java.util.Set;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class PlayerRageConnectionMixin {
    @Shadow public ServerPlayer player;

    /** This tick's transient simulation is followed by vanilla restoring the connection's position. */
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;doTick()V"))
    private void combatprototype$excludeRolledBackMotion(ServerPlayer player, Operation<Void> original) {
        var previous = PlayerRageKnockback.beginRolledBackSimulation(player);
        try {
            original.call(player);
        } finally {
            PlayerRageKnockback.endRolledBackSimulation(previous);
        }
    }

    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;setOnGroundWithMovement(ZLnet/minecraft/world/phys/Vec3;)V"))
    private void combatprototype$observeAcceptedPosition(ServerPlayer player, boolean onGround, Vec3 motion,
                                                        Operation<Void> original, ServerboundMovePlayerPacket packet,
                                                        @Local(ordinal = 0) AABB previousBox) {
        original.call(player, onGround, motion);
        if (packet.hasPosition()) PlayerRageKnockback.acceptedMove(player, previousBox, motion, onGround);
    }

    @Inject(method = "teleport(DDDFFLjava/util/Set;)V", at = @At("HEAD"))
    private void combatprototype$forgetDisplacement(double x, double y, double z, float yaw, float pitch,
                                                    Set<RelativeMovement> flags, CallbackInfo ci) {
        PlayerRageKnockback.clear(player);
    }
}
