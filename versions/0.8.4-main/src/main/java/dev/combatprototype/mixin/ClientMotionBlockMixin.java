package dev.combatprototype.mixin;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.client.ClientMotionState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
@Mixin(Block.class)
abstract class ClientMotionBlockMixin {
    @WrapOperation(method="updateEntityAfterFallOn",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/Entity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void combatprototype$groundContact(Entity e,Vec3 value,Operation<Void> original){ClientMotionState.affine(e,value,new Vec3(1,0,1),Vec3.ZERO,()->original.call(e,value));}
}
