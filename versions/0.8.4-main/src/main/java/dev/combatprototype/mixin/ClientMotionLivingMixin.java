package dev.combatprototype.mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.client.ClientMotionState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;
@Mixin(LivingEntity.class)
abstract class ClientMotionLivingMixin {
    @WrapMethod(method="travel")
    private void combatprototype$travelFrame(Vec3 input,Operation<Void> original){var f=ClientMotionState.beginTravel((LivingEntity)(Object)this);try{original.call(input);}finally{ClientMotionState.endTravel(f);}}
    @WrapOperation(method="travel",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/LivingEntity;handleRelativeFrictionAndCalculateMovement(Lnet/minecraft/world/phys/Vec3;F)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 combatprototype$groundFriction(LivingEntity e,Vec3 input,float friction,Operation<Vec3> original){ClientMotionState.ground(e,friction);return original.call(e,input,friction);}
    @WrapOperation(method="travel",slice=@Slice(from=@At(value="INVOKE",target="Lnet/minecraft/world/entity/LivingEntity;handleRelativeFrictionAndCalculateMovement(Lnet/minecraft/world/phys/Vec3;F)Lnet/minecraft/world/phys/Vec3;")),at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(DDD)V"))
    private void combatprototype$nativeFrictionGravity(LivingEntity e,double x,double y,double z,Operation<Void> original){ClientMotionState.groundWrite(e,new Vec3(x,y,z),()->original.call(e,x,y,z));}
    @WrapOperation(method="handleRelativeFrictionAndCalculateMovement",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void combatprototype$climbCheck(LivingEntity e,Vec3 v,Operation<Void> original){if(e.onClimbable())original.call(e,v);else ClientMotionState.affine(e,v,new Vec3(1,1,1),Vec3.ZERO,()->original.call(e,v));}
    @WrapOperation(method="jumpFromGround",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(DDD)V"))
    private void combatprototype$jumpY(LivingEntity e,double x,double y,double z,Operation<Void> original){ClientMotionState.affine(e,new Vec3(x,y,z),new Vec3(1,0,1),new Vec3(0,y,0),()->original.call(e,x,y,z));}
    @WrapOperation(method="aiStep",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(DDD)V",ordinal=0))
    private void combatprototype$smallMotion(LivingEntity e,double x,double y,double z,Operation<Void> original){ClientMotionState.threshold(e,new Vec3(x,y,z),()->original.call(e,x,y,z));}
    @WrapOperation(method="aiStep",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V",ordinal=0))
    private void combatprototype$remoteDrag(LivingEntity e,Vec3 value,Operation<Void> original){ClientMotionState.affine(e,value,new Vec3(.98,.98,.98),Vec3.ZERO,()->original.call(e,value));}
}
