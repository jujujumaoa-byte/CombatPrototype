package dev.combatprototype.mixin;

import net.minecraft.world.entity.projectile.ThrownTrident;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ThrownTrident.class)
public interface TridentDodgeAccess {
    @Accessor("dealtDamage") boolean combatprototype$dealtDamage();
}
