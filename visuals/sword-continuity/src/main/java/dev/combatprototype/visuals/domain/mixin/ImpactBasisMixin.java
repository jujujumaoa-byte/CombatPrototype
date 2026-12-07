package dev.combatprototype.visuals.domain.mixin;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.combatprototype.visuals.client.ImpactFeel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(EntityRenderDispatcher.class)
abstract class ImpactBasisMixin {
    @Inject(method="render",at=@At("HEAD"))
    private void impact$base(Entity e,double x,double y,double z,float yaw,float partial,PoseStack pose,
                              MultiBufferSource buffers,int light,CallbackInfo ci){
        ImpactFeel.dispatch(e,pose,x,y,z,partial);
    }
}
