package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.defense.NonLivingAttackContext;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ItemFrame;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemFrame.class)
abstract class ItemFrameTimeStopDamageMixin {
    @WrapOperation(method = "hurt", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/decoration/ItemFrame;dropItem(Lnet/minecraft/world/entity/Entity;Z)V"))
    private void combatprototype$actualFrameContentLoss(ItemFrame frame, Entity actor, boolean includeFrame,
                                                       Operation<Void> original, DamageSource source, float amount) {
        boolean occupied = !frame.getItem().isEmpty();
        original.call(frame, actor, includeFrame);
        if (occupied && frame.getItem().isEmpty()) NonLivingAttackContext.actualChange(frame, source, amount);
    }
}
