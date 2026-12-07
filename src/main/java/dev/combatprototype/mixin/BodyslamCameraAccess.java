package dev.combatprototype.mixin;

import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Camera.class)
public interface BodyslamCameraAccess {
    @Invoker("setPosition") void combatprototype$setPosition(Vec3 position);
    @Invoker("setRotation") void combatprototype$setRotation(float yaw, float pitch, float roll);
    @Accessor("detached") void combatprototype$setDetached(boolean detached);
}
