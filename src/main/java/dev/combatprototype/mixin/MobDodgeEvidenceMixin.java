package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.PerfectDodgeManager;
import dev.combatprototype.threat.VanillaMeleeThreats;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Mob.class)
abstract class MobDodgeEvidenceMixin {
    @WrapOperation(method = "doHurtTarget", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDD)V"))
    private void combatprototype$filterFollowup(net.minecraft.world.entity.LivingEntity target, double strength, double x, double z,
                   Operation<Void> original, @com.llamalad7.mixinextras.sugar.Local DamageSource source) {
        dev.combatprototype.defense.AxeImpact.knockback(target, source, () -> original.call(target, strength, x, z));
    }

    @Shadow protected abstract AABB getAttackBoundingBox();
    @WrapOperation(method="doHurtTarget",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private boolean combatprototype$committedAttack(Entity target,DamageSource source,float amount,Operation<Boolean> original){
        Mob mob=(Mob)(Object)this;
        if(mob.level().isClientSide)return original.call(target,source,amount);
        try(var ignored=PerfectDodgeManager.attack(mob,PerfectCounterattack.nextActionId())){
            PerfectDodgeManager.meleeNearMiss(mob,target,source,amount,getAttackBoundingBox());
            return VanillaMeleeThreats.directMelee(mob, target, source, amount, getAttackBoundingBox(),
                    () -> original.call(target, source, amount));
        }
    }
}
