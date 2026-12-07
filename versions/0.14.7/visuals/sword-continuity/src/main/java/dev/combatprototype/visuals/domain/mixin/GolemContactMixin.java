package dev.combatprototype.visuals.domain.mixin;

import dev.combatprototype.visuals.client.ContactRecoil;
import net.minecraft.client.model.IronGolemModel;
import net.minecraft.world.entity.animal.IronGolem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(IronGolemModel.class)
abstract class GolemContactMixin {
    @Inject(method="prepareMobModel(Lnet/minecraft/world/entity/animal/IronGolem;FFF)V",at=@At("RETURN"))
    private void combatprototype$shoulder(IronGolem actor,float swing,float amount,float partial,CallbackInfo ci){
        ContactRecoil.golem((IronGolemModel<?>)(Object)this,actor,partial);
    }
}
