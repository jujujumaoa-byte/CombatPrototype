package dev.combatprototype.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Only the attribution fields normally written by hurt; no damage or death implementation is copied. */
@Mixin(LivingEntity.class)
public interface LivingEntityDamageAccess {
    @Accessor("dead") boolean combatprototype$isDeathStarted();
    @Accessor("lastHurt") float combatprototype$lastHurt();
    @Invoker("isDamageSourceBlocked") boolean combatprototype$blocked(DamageSource source);
    @Accessor("lastDamageSource") void combatprototype$lastDamageSource(DamageSource source);
    @Accessor("lastDamageStamp") void combatprototype$lastDamageStamp(long tick);
    @Accessor("lastHurtByPlayerTime") void combatprototype$lastHurtByPlayerTime(int ticks);
}
