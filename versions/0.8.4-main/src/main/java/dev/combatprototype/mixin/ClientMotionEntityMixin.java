package dev.combatprototype.mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.client.ClientMotionState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(Entity.class)
abstract class ClientMotionEntityMixin {
    @Inject(method="setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V",at=@At("HEAD"))
    private void combatprototype$foreignSetter(Vec3 value,CallbackInfo ci){ClientMotionState.setter((Entity)(Object)this,value);}
    @WrapOperation(method={"moveRelative","push(DDD)V","addDeltaMovement"},at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/Entity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void combatprototype$knownAddition(Entity e,Vec3 value,Operation<Void> original){ClientMotionState.add(e,value,()->original.call(e,value));}
    @WrapMethod(method="move")
    private void combatprototype$moveFrame(MoverType type,Vec3 attempted,Operation<Void> original){var f=ClientMotionState.beginMove((Entity)(Object)this);try{original.call(type,attempted);}finally{ClientMotionState.endMove(f);}}
    @WrapOperation(method="move",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/Entity;collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 combatprototype$collide(Entity e,Vec3 input,Operation<Vec3> original){var result=original.call(e,input);ClientMotionState.collision(e,input,result);return result;}
    @WrapOperation(method="move",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/Entity;setDeltaMovement(DDD)V"))
    private void combatprototype$collisionAxes(Entity e,double x,double y,double z,Operation<Void> original){ClientMotionState.collisionWrite(e,new Vec3(x,y,z),()->original.call(e,x,y,z));}
    @WrapOperation(method="move",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/Entity;getBlockSpeedFactor()F"))
    private float combatprototype$blockSpeed(Entity e,Operation<Float> original){float factor=original.call(e);ClientMotionState.speed(e,factor);return factor;}
    @WrapOperation(method="move",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/Entity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V",ordinal=1))
    private void combatprototype$blockScale(Entity e,Vec3 value,Operation<Void> original){ClientMotionState.speedWrite(e,value,()->original.call(e,value));}
}
