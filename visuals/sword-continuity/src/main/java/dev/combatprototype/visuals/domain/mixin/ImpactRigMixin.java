package dev.combatprototype.visuals.domain.mixin;
import dev.combatprototype.client.bodyslam.BodyslamRig;
import dev.combatprototype.network.BodyslamStatePayload;
import dev.combatprototype.visuals.client.ImpactFeel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(value=BodyslamRig.class,remap=false)
abstract class ImpactRigMixin {
    @Inject(method="sample",at=@At("RETURN"),cancellable=true)
    private static void impact$caster(BodyslamStatePayload s,float partial,CallbackInfoReturnable<BodyslamRig.Frame> ci){
        if(s!=null)ci.setReturnValue(ImpactFeel.rig(s.caster(),ci.getReturnValue()));
    }
    @Inject(method="sampleVictim",at=@At("RETURN"),cancellable=true)
    private static void impact$victim(BodyslamStatePayload s,float partial,CallbackInfoReturnable<BodyslamRig.Frame> ci){
        if(s!=null)ci.setReturnValue(ImpactFeel.rig(s.target(),ci.getReturnValue()));
    }
}
