package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.combatprototype.defense.NonLivingAttackContext;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import org.spongepowered.asm.mixin.Mixin;

/** Only these real vanilla hurt bodies own this scope; generic removal is not an attack. */
@Mixin({EndCrystal.class, BlockAttachedEntity.class, ItemFrame.class})
abstract class NonLivingTimeStopHurtMixin {
    @WrapMethod(method = "hurt")
    private boolean combatprototype$nonLivingAttackScope(DamageSource source, float amount, Operation<Boolean> original) {
        Entity target = (Entity)(Object)this;
        if (target.level().isClientSide) return original.call(source, amount);
        var attempt = NonLivingAttackContext.enter(target, source, amount);
        try { return original.call(source, amount); }
        finally { NonLivingAttackContext.exit(attempt); }
    }
}
