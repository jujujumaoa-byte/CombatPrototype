package dev.combatprototype.mixin;

import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LivingEntity.class)
public interface LivingEffectRemovalAccess {
    @Invoker("onEffectRemoved") void combatprototype$effectRemoved(MobEffectInstance effect);
}
