package dev.combatprototype.visuals.domain.mixin;
import dev.combatprototype.visuals.client.ImpactFeel;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(value=Camera.class, priority=850)
abstract class ImpactCameraMixin {
    @Shadow protected abstract void setPosition(double x,double y,double z);
    @Shadow public abstract Vec3 getPosition();
    @Inject(method="setup",at=@At("RETURN"))
    private void impact$displace(BlockGetter level,Entity actor,boolean detached,boolean flipped,float partial,CallbackInfo ci){
        Vec3 shift=ImpactFeel.camera(partial);if(shift.lengthSqr()<1e-12)return;
        Vec3 at=getPosition().add(shift);setPosition(at.x,at.y,at.z);
    }
}
