package dev.combatprototype.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Only the attribution fields normally written by hurt; no damage or death implementation is copied. */
@Mixin(LivingEntity.class)
public interface LivingEntityDamageAccess {
    @Accessor("dead") boolean combatprototype$isDeathStarted();
    @Accessor("lastDamageSource") void combatprototype$lastDamageSource(DamageSource source);
    @Accessor("lastDamageStamp") void combatprototype$lastDamageStamp(long tick);
    @Accessor("lastHurtByPlayerTime") void combatprototype$lastHurtByPlayerTime(int ticks);
}
