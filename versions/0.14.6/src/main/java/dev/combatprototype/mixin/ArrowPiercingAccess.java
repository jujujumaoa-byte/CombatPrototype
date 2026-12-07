package dev.combatprototype.mixin;

import net.minecraft.world.entity.projectile.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** 1.21.1 has a public getter but a private setter; special lock arrows must stop at one actual collision. */
@Mixin(AbstractArrow.class)
public interface ArrowPiercingAccess {
    @Invoker("setPierceLevel") void combatprototype$setPiercing(byte level);
}
