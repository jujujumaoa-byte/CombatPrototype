package dev.combatprototype.mixin;

import net.minecraft.world.entity.projectile.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractArrow.class)
public interface ProjectileDodgeAccess {
    @Accessor("inGround") boolean combatprototype$inGround();
}
