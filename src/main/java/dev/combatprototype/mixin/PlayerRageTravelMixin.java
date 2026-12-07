package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.combatprototype.playerrage.PlayerRageKnockback;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(LivingEntity.class)
abstract class PlayerRageTravelMixin {
    @WrapMethod(method = "travel")
    private void combatprototype$observePassiveTravel(Vec3 input, Operation<Void> original) {
        if (!((Object) this instanceof ServerPlayer player)) {
            original.call(input);
            return;
        }
        var flight = PlayerRageKnockback.beginTravel(player, input);
        original.call(input);
        PlayerRageKnockback.endTravel(player, flight);
    }
}
