package dev.combatprototype.visuals.domain.mixin;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.combatprototype.visuals.client.SusanooFireMesh;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ThrownItemRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.LargeFireball;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(ThrownItemRenderer.class)
abstract class FireballRendererMixin {
    @Inject(method="render",at=@At("HEAD"),cancellable=true)
    private void combatprototype$fire(Entity e,float yaw,float partial,PoseStack pose,MultiBufferSource buffers,int light,CallbackInfo ci){
        if(SusanooFireMesh.owns(e)){SusanooFireMesh.draw((LargeFireball)e,partial,pose,buffers);ci.cancel();}
    }
}
