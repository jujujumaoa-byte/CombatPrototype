package dev.combatprototype.visuals.mixin;

import dev.combatprototype.visuals.VisualServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "dev.combatprototype.defense.TimeStopManager$TimeStop", remap = false)
abstract class TimeStopVisualMixin {
    @Shadow @Final Vec3 center;
    @Shadow @Final double radius;

    @Inject(method = "<init>(Lnet/minecraft/server/level/ServerPlayer;ZLdev/combatprototype/defense/TimeStopManager$Confrontation;J)V",
            at = @At("RETURN"))
    private void cpvisuals$origin(ServerPlayer owner, boolean rated, @Coerce Object confrontation,
                                  long emergencyGeneration, CallbackInfo ci) {
        try {
            VisualServer.timeStopCreated(owner, center, radius);
        } catch (RuntimeException ignored) {
            // Presentation cannot interrupt time-stop creation.
        }
    }
}
