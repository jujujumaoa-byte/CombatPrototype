package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.combatprototype.attack.LethalDamage;
import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.playerrage.PlayerRage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** ServerPlayer.die does not call LivingEntity.die. NeoForge can return early before this tail. */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerParryKillMixin {
    @Unique private boolean combatprototype$creditedDeath;

    @WrapOperation(method = "die", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/common/CommonHooks;onLivingDeath(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;)Z"))
    private boolean combatprototype$adjudicateDeath(LivingEntity target, DamageSource source, Operation<Boolean> original) {
        return LethalDamage.tryPlayerDeath((ServerPlayer) target, source, () -> original.call(target, source));
    }

    @Inject(method = "die", at = @At("TAIL"))
    private void combatprototype$creditConfirmedPvpDeath(DamageSource source, CallbackInfo ci) {
        OrdinaryDamage.deathCommitted((ServerPlayer) (Object) this, source);
        PlayerRage.deathCommitted((ServerPlayer) (Object) this);
        TimeStopManager.deathCommitted((ServerPlayer) (Object) this, source);
        if (combatprototype$creditedDeath) return;
        combatprototype$creditedDeath = true; // Vanilla respawn creates a new ServerPlayer.
        ParryManager.creditDeath((ServerPlayer) (Object) this, source);
    }
}
