package dev.combatprototype.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Projectile.class)
public interface ProjectileCollisionAccess {
    @Invoker("canHitEntity") boolean combatprototype$canHit(Entity target);
}
