package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.attack.SpareDamage;
import dev.combatprototype.defense.ParryDamageHistory;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

/** Player overrides actuallyHurt, and its bytecode owns these calls with Player, not LivingEntity. */
@Mixin(Player.class)
abstract class ParryPlayerHealthLossMixin {
    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/common/damagesource/DamageContainer;getNewDamage()F"),
            slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;setAbsorptionAmount(F)V")))
    private float combatprototype$limitSparedDamage(DamageContainer container, Operation<Float> original) {
        return SpareDamage.limit((Player) (Object) this, container, original.call(container));
    }

    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;setHealth(F)V"))
    private void combatprototype$measureHealth(Player target, float value, Operation<Void> original, DamageSource source, float amount) {
        float before = target.getHealth();
        original.call(target, value);
        ParryDamageHistory.healthWrite(target, source, before, target.getHealth());
    }
    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;setAbsorptionAmount(F)V"))
    private void combatprototype$measureAbsorption(Player target, float value, Operation<Void> original, DamageSource source, float amount) {
        float before = target.getAbsorptionAmount();
        original.call(target, value);
        ParryDamageHistory.absorptionWrite(target, source, before, target.getAbsorptionAmount());
    }
}
