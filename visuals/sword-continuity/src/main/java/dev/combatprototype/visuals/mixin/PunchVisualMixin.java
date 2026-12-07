package dev.combatprototype.visuals.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.KnockbackSource;
import dev.combatprototype.attack.PunchHandler;
import dev.combatprototype.visuals.VisualServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = PunchHandler.class, remap = false)
abstract class PunchVisualMixin {
    @WrapMethod(method = "manualPunch(Lnet/minecraft/server/level/ServerPlayer;ZJLdev/combatprototype/attack/ChargedAttackReleasedEvent$Source;Ldev/combatprototype/attack/KnockbackSource;Z)Z")
    private static boolean cpvisuals$punch(ServerPlayer player, boolean blackFlash, long token,
                                          ChargedAttackReleasedEvent.Source source, KnockbackSource knockbackSource,
                                          boolean allowOrdinaryPressure, Operation<Boolean> original) {
        VisualServer.beginPunch(player, blackFlash, token);
        boolean completed = false;
        try {
            boolean hit = original.call(player, blackFlash, token, source, knockbackSource, allowOrdinaryPressure);
            completed = true;
            return hit;
        } finally {
            try {
                VisualServer.endPunch(completed);
            } catch (RuntimeException ignored) {
                // Presentation cannot change the result of a completed attack.
            }
        }
    }
}
