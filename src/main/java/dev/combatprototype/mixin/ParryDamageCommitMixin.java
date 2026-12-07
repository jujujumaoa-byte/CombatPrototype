package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.attack.CombatHitScope;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.defense.ParryImpactGuard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Later listeners cannot undo a committed parry between Pre and absorption/health settlement. */
@Mixin({LivingEntity.class, Player.class})
abstract class ParryDamageCommitMixin {
    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/common/CommonHooks;onLivingDamagePre(Lnet/minecraft/world/entity/LivingEntity;Lnet/neoforged/neoforge/common/damagesource/DamageContainer;)F"))
    private float combatprototype$commitParry(LivingEntity target, DamageContainer container, Operation<Float> original) {
        float damage = original.call(target, container);
        if (ParryImpactGuard.isParried(target, container.getSource())) {
            container.setNewDamage(0);
            return 0;
        }
        if (target instanceof ServerPlayer player) {
            damage = AxeDefense.reduceHeld(player, container, damage);
            damage = dev.combatprototype.defense.SusanooManager.reduceGuard(player, container, damage);
        }
        float limited = CombatHitScope.limitProtectedHealthDamage(target, container.getSource(), damage);
        if (limited < damage) container.setNewDamage(limited);
        return limited;
    }
}
