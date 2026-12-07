package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import dev.combatprototype.attack.FistKnockback;
import dev.combatprototype.defense.AxeImpact;
import dev.combatprototype.playerrage.PlayerRageIncoming;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import dev.combatprototype.defense.ParryDamageHistory;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerPlayer;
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
        var incoming = target instanceof ServerPlayer player ? PlayerRageIncoming.beginKnockback(player) : null;
        try { original.call(strength, ratioX, ratioZ); }
        finally {
            if (incoming != null) PlayerRageIncoming.endKnockback(incoming);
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

    @Inject(method = "knockback", at = @At("HEAD"))
    private void combatprototype$takeAxeBlock(double strength, double x, double z, CallbackInfo ci,
                                               @Share("axeBlock") LocalBooleanRef block) {
        block.set(AxeImpact.takeBlock((LivingEntity) (Object) this));
    }

    @WrapOperation(method = "knockback", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(DDD)V"))
    private void combatprototype$measureOwnKnockback(LivingEntity target, double x, double y, double z, Operation<Void> original,
                                                      @Share("axeBlock") LocalBooleanRef block) {
        var before = target.getDeltaMovement();
        if (block.get()) {
            // Vanilla halves horizontal motion before adding the attack vector. Preserve all
            // existing motion and scale only the new vector, after event and resistance changes.
            x = before.x + (x - before.x * 0.5) * AxeImpact.BLOCK_HORIZONTAL;
            y = before.y;
            z = before.z + (z - before.z * 0.5) * AxeImpact.BLOCK_HORIZONTAL;
        }
        original.call(target, x, y, z);
        if (!target.level().isClientSide) {
            ParryDamageHistory.knockbackWrite(target, before, target.getDeltaMovement());
            FistKnockback.recordWrite(target, before, target.getDeltaMovement());
            if (target instanceof ServerPlayer player) PlayerRageIncoming.knockbackWrite(player, before, target.getDeltaMovement());
        }
    }
}
