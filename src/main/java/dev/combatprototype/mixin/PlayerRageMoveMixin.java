package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.combatprototype.playerrage.PlayerRageKnockback;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(Entity.class)
abstract class PlayerRageMoveMixin {
    @WrapMethod(method = "move")
    private void combatprototype$observeIncomingDisplacement(MoverType type, Vec3 requested, Operation<Void> original) {
        if (!((Object) this instanceof ServerPlayer player)) {
            original.call(type, requested);
            return;
        }
        var flight = PlayerRageKnockback.beginMove(player, type, requested);
        original.call(type, requested);
        PlayerRageKnockback.endMove(player, flight, requested);
    }
}
