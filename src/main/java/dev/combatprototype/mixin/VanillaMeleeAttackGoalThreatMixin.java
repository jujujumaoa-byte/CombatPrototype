package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.rage.RedEyeRevolt;
import dev.combatprototype.threat.VanillaMeleeThreats;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.ZombieAttackGoal;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.monster.Zombie;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MeleeAttackGoal.class)
abstract class VanillaMeleeAttackGoalThreatMixin {
    @Shadow @Final protected PathfinderMob mob;

    @Inject(method = "checkAndPerformAttack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/ai/goal/MeleeAttackGoal;resetAttackCooldown()V"), cancellable = true)
    private void combatprototype$deferAttackDuringRevoltRecovery(CallbackInfo ci) {
        boolean supported = combatprototype$isVanillaZombieGoal()
                || (MeleeAttackGoal.class.equals(getClass()) && mob.getClass() == IronGolem.class);
        if (supported && RedEyeRevolt.recovering(mob)) ci.cancel();
    }

    @WrapOperation(method = "checkAndPerformAttack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/PathfinderMob;doHurtTarget(Lnet/minecraft/world/entity/Entity;)Z"))
    private boolean combatprototype$performNativeStrike(PathfinderMob attacker, Entity victim, Operation<Boolean> original) {
        if (VanillaMeleeThreats.startWindup((MeleeAttackGoal) (Object) this, attacker, victim)) return true;
        boolean hit = original.call(attacker, victim);
        if (!hit && combatprototype$isVanillaZombieGoal()) RedEyeRevolt.nativeAttack(attacker);
        return hit;
    }

    private boolean combatprototype$isVanillaZombieGoal() {
        return ZombieAttackGoal.class.equals(getClass()) && mob.getClass() == Zombie.class;
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/ai/navigation/PathNavigation;moveTo(Lnet/minecraft/world/entity/Entity;D)Z"))
    private boolean combatprototype$holdGolemPosition(PathNavigation navigation, Entity target, double speed,
                                                       Operation<Boolean> original) {
        return VanillaMeleeThreats.holdingPosition((MeleeAttackGoal) (Object) this, mob)
                || original.call(navigation, target, speed);
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void combatprototype$resolveGolem(CallbackInfo ci) {
        VanillaMeleeThreats.tickGoal((MeleeAttackGoal) (Object) this, mob);
    }

    @Inject(method = "stop", at = @At("HEAD"))
    private void combatprototype$stopGolem(CallbackInfo ci) {
        VanillaMeleeThreats.stopGoal((MeleeAttackGoal) (Object) this, mob);
    }
}
