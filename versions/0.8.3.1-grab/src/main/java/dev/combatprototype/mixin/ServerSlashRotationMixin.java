package dev.combatprototype.mixin;

import dev.combatprototype.attack.SwordSlashHandler;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Entity.class)
abstract class ServerSlashRotationMixin {
    @ModifyVariable(method = "setYRot", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private float combatprototype$clampSlashYaw(float yaw) {
        return SwordSlashHandler.clampServerYaw((Entity) (Object) this, yaw);
    }
}
