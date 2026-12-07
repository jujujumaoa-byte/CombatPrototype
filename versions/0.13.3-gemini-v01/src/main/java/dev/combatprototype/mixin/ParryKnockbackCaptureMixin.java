package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import dev.combatprototype.attack.FistKnockback;
import dev.combatprototype.defense.ParryDamageHistory;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Measures the actual owned write, excluding nested damage/pushes in the knockback event. */
@Mixin(LivingEntity.class)
abstract class ParryKnockbackCaptureMixin {
    @WrapMethod(method = "knockback")
    private void combatprototype$ownKnockbackInvocation(double strength, double ratioX, double ratioZ, Operation<Void> original) {
        LivingEntity target = (LivingEntity) (Object) this;
        if (target.level().isClientSide) { original.call(strength, ratioX, ratioZ); return; }
        var previousFist = FistKnockback.enter(target);
        var frame = ParryDamageHistory.enterKnockback(target);
        try { original.call(strength, ratioX, ratioZ); }
        finally {
            ParryDamageHistory.exitKnockback(frame);
            FistKnockback.exit(previousFist);
        }
    }

    @WrapOperation(method = "knockback", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;getAttributeValue(Lnet/minecraft/core/Holder;)D"))
    private double combatprototype$fistResistance(LivingEntity target, Holder<Attribute> attribute, Operation<Double> original) {
        return attribute.equals(Attributes.KNOCKBACK_RESISTANCE) && FistKnockback.ignoresResistance(target)
                ? 0 : original.call(target, attribute);
    }

    @WrapOperation(method = "knockback", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(DDD)V"))
    private void combatprototype$measureOwnKnockback(LivingEntity target, double x, double y, double z, Operation<Void> original) {
        var before = target.getDeltaMovement();
        original.call(target, x, y, z);
        if (!target.level().isClientSide) {
            ParryDamageHistory.knockbackWrite(target, before, target.getDeltaMovement());
            FistKnockback.recordWrite(target, before, target.getDeltaMovement());
        }
    }
}
