package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.combatprototype.playerrage.PlayerRageIncoming;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ServerPlayer.class)
abstract class PlayerRageLandingMixin {
    @WrapMethod(method = "doCheckFallDamage")
    private void combatprototype$ownProvenLanding(double dx, double dy, double dz, boolean onGround, Operation<Void> original) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        var landing = PlayerRageIncoming.beginLanding(player, dx, dy, dz, onGround);
        try {
            original.call(dx, dy, dz, onGround);
        } finally {
            PlayerRageIncoming.endLanding(landing);
        }
    }
}
