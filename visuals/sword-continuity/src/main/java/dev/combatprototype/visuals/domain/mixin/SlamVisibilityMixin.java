package dev.combatprototype.visuals.domain.mixin;
import dev.combatprototype.client.ClientBodyslamState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderer.class)
abstract class SlamVisibilityMixin {
    @Inject(method="shouldRender",at=@At("HEAD"),cancellable=true)
    private void impact$visibleAtRenderedAnchor(Entity entity,Frustum frustum,double eyeX,double eyeY,double eyeZ,CallbackInfoReturnable<Boolean> result){
        var state=ClientBodyslamState.target(entity);
        boolean victim=state!=null;
        if(!victim)state=ClientBodyslamState.caster(entity);
        if(state==null || state.branch()==dev.combatprototype.ultimate.BodyslamTimeline.Branch.NONE)return;
        float partial=Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        Vec3 at=ClientBodyslamState.renderedPosition(state,victim,partial);
        if(victim)at=at.add(ClientBodyslamState.aerialGripOffset(state,partial));
        if(at.distanceToSqr(eyeX,eyeY,eyeZ)>96*96)return;
        double extent=Math.max(entity.getBbWidth(),entity.getType().getDimensions().height())+1;
        if(frustum.isVisible(new AABB(at,at).inflate(extent)))result.setReturnValue(true);
    }
}
