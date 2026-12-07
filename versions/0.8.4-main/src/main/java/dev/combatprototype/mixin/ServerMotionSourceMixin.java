package dev.combatprototype.mixin;
import dev.combatprototype.defense.MotionWriteClock;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(Entity.class)
abstract class ServerMotionSourceMixin {
    @Inject(method="setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V",at=@At("HEAD"))
    private void combatprototype$writeRevision(Vec3 velocity,CallbackInfo ci){if((Object)this instanceof ServerPlayer player)MotionWriteClock.changed(player);}
}
