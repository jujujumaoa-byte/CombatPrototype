package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.threat.VanillaMeleeThreats;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.level.Level;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(IronGolem.class)
abstract class IronGolemThreatMixin {
    @WrapWithCondition(method = "doHurtTarget", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;broadcastEntityEvent(Lnet/minecraft/world/entity/Entity;B)V"))
    private boolean combatprototype$singleAttackCue(Level level, Entity entity, byte event) {
        return !VanillaMeleeThreats.delayedStrike((IronGolem) (Object) this);
    }

    @WrapWithCondition(method = "doHurtTarget", at = @At(value = "FIELD",
            target = "Lnet/minecraft/world/entity/animal/IronGolem;attackAnimationTick:I", opcode = Opcodes.PUTFIELD))
    private boolean combatprototype$singleAnimation(IronGolem golem, int tick) {
        return !VanillaMeleeThreats.delayedStrike(golem);
    }

    @WrapOperation(method = "doHurtTarget", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private boolean combatprototype$golemThreatHurt(Entity target, DamageSource source, float amount, Operation<Boolean> original) {
        return VanillaMeleeThreats.golemHurt((IronGolem) (Object) this, target, source, () -> original.call(target, source, amount));
    }
}
