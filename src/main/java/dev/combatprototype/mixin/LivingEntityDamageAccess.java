package dev.combatprototype.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Native internals used for damage attribution, protection, and equipment damage snapshots. */
@Mixin(LivingEntity.class)
public interface LivingEntityDamageAccess {
    @Accessor("dead") boolean combatprototype$isDeathStarted();
    @Accessor("lastHurt") float combatprototype$lastHurt();
    @Invoker("isDamageSourceBlocked") boolean combatprototype$blocked(DamageSource source);
    @Invoker("checkTotemDeathProtection") boolean combatprototype$checkTotemDeathProtection(DamageSource source);
    @Invoker("getLastHandItem") ItemStack combatprototype$lastHandItem(EquipmentSlot slot);
    @Invoker("getLastArmorItem") ItemStack combatprototype$lastArmorItem(EquipmentSlot slot);
    @Accessor("lastDamageSource") void combatprototype$lastDamageSource(DamageSource source);
    @Accessor("lastDamageStamp") void combatprototype$lastDamageStamp(long tick);
    @Accessor("lastHurtByPlayerTime") void combatprototype$lastHurtByPlayerTime(int ticks);
}
