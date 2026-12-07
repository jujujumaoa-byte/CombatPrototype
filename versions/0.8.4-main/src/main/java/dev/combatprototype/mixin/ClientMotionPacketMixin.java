package dev.combatprototype.mixin;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.client.ClientMotionState;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
@Mixin(ClientPacketListener.class)
abstract class ClientMotionPacketMixin {
    @WrapOperation(method="handleSetEntityMotion",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/Entity;lerpMotion(DDD)V"))
    private void combatprototype$ownedNativeMotion(Entity entity,double x,double y,double z,Operation<Void> original){ClientMotionState.nativePacket(entity,new Vec3(x,y,z),()->original.call(entity,x,y,z));}
}
