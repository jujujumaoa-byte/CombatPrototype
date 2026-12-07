package dev.combatprototype.mixin;

import net.minecraft.world.entity.animal.IronGolem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(IronGolem.class)
public interface IronGolemThreatAccess {
    @Accessor("attackAnimationTick") void combatprototype$setAttackAnimationTick(int tick);
}
