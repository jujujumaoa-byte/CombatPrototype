package dev.combatprototype.visuals.domain.mixin;

import dev.combatprototype.visuals.client.CsprAxe;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Remove SPA's back-to-hand draw from this actor's pose before the rig samples it. */
@Pseudo
@Mixin(targets="com.huaxiaosheng.spapacks.client.Decisions",remap=false)
abstract class AxeEquipCompatibility {
    @Inject(method="update",at=@At("RETURN"),require=0)
    private void axeEquip(LivingEntity actor,double time,float yaw,float pitch,@Coerce Object clips,CallbackInfoReturnable<?> result){
        if(result.getReturnValue() instanceof AxePlanAccess plan && CsprAxe.ownsEquip(actor))
            plan.cspr$layers().removeIf(layer->layer instanceof AxeLayerAccess l && "draw".equals(l.cspr$action()));
    }
}


@Pseudo
@Mixin(targets="com.huaxiaosheng.spapacks.client.PlayerAnimations",remap=false)
abstract class AxeRevealCompatibility {
    @Inject(method="itemReveal",at=@At("HEAD"),cancellable=true,require=0)
    private static void keepAxeVisible(AbstractClientPlayer actor,CallbackInfoReturnable<Float> result){
        if(CsprAxe.ownsEquip(actor))result.setReturnValue(1f);
    }
}
