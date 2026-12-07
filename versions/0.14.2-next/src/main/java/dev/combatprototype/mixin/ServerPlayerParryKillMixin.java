package dev.combatprototype.mixin;

import dev.combatprototype.defense.ParryManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** ServerPlayer.die does not call LivingEntity.die. NeoForge can return early before this tail. */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerParryKillMixin {
    @Unique private boolean combatprototype$creditedDeath;

    @Inject(method = "die", at = @At("TAIL"))
    private void combatprototype$creditConfirmedPvpDeath(DamageSource source, CallbackInfo ci) {
        if (combatprototype$creditedDeath) return;
        combatprototype$creditedDeath = true; // Vanilla respawn creates a new ServerPlayer.
        ParryManager.creditDeath((ServerPlayer) (Object) this, source);
    }
}
