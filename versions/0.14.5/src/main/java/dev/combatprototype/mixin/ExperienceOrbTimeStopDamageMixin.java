package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.defense.NonLivingAttackContext;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.ExperienceOrb;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ExperienceOrb.class)
abstract class ExperienceOrbTimeStopDamageMixin {
    @Shadow private int health;

    @WrapOperation(method = "hurt", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lnet/minecraft/world/entity/ExperienceOrb;health:I"))
    private void combatprototype$actualOrbHealthLoss(ExperienceOrb target, int value, Operation<Void> original,
                                                    DamageSource source, float amount) {
        int before = health;
        original.call(target, value);
        NonLivingAttackContext.healthChanged(target, source, amount, before, health);
    }
}
