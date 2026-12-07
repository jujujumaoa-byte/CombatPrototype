package dev.combatprototype.mixin;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.ZombieAttackGoal;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(MeleeAttackGoal.class)
abstract class ZombieTrialGoalMixin {
    @Shadow @Final protected PathfinderMob mob;
    @Inject(method="checkAndPerformAttack",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/PathfinderMob;swing(Lnet/minecraft/world/InteractionHand;)V"),cancellable=true)
    private void trialSwing(LivingEntity target,CallbackInfo ci){
        if(((Object)this).getClass()==ZombieAttackGoal.class && dev.combatprototype.defense.ZombieTrial.begin(mob,target))ci.cancel();
    }
}
