package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.attack.CombatHitScope;
import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.attack.SpareDamage;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.playerrage.PlayerRageIncoming;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

/** Player overrides actuallyHurt, and its bytecode owns these calls with Player, not LivingEntity. */
@Mixin(Player.class)
abstract class ParryPlayerHealthLossMixin {
    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/common/damagesource/DamageContainer;getNewDamage()F"),
            slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;setAbsorptionAmount(F)V")))
    private float combatprototype$limitSparedDamage(DamageContainer container, Operation<Float> original) {
        return SpareDamage.limit((Player) (Object) this, container, original.call(container));
    }

    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;setHealth(F)V"))
    private void combatprototype$measureHealth(Player target, float value, Operation<Void> original, DamageSource source, float amount) {
        float before = target.getHealth();
        float maxHealth = target.getMaxHealth();
        original.call(target, value);
        float after = target.getHealth();
        OrdinaryDamage.healthWrite(target, source, before, after);
        ParryDamageHistory.healthWrite(target, source, before, after);
        CombatHitScope.ratingHealthWrite(target, source, before, after, maxHealth);
        PlayerRageIncoming.healthWrite(target, source, before, after);
    }
    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;setAbsorptionAmount(F)V"))
    private void combatprototype$measureAbsorption(Player target, float value, Operation<Void> original, DamageSource source, float amount) {
        float before = target.getAbsorptionAmount();
        original.call(target, value);
        float after = target.getAbsorptionAmount();
        OrdinaryDamage.absorptionWrite(target, source, before, after);
        ParryDamageHistory.absorptionWrite(target, source, before, after);
        PlayerRageIncoming.absorptionWrite(target, source, before, after);
    }

    @WrapOperation(method = "actuallyHurt", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/common/CommonHooks;onLivingDamagePost(Lnet/minecraft/world/entity/LivingEntity;Lnet/neoforged/neoforge/common/damagesource/DamageContainer;)V"))
    private void combatprototype$finishIncomingDamage(LivingEntity target, DamageContainer damage, Operation<Void> original) {
        PlayerRageIncoming.finishDamage((Player) target, damage.getSource());
        original.call(target, damage);
    }
}
