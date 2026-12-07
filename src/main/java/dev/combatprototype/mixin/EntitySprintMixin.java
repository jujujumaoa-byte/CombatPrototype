package dev.combatprototype.mixin;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.control.ChargeControl;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(LivingEntity.class)
abstract class EntitySprintMixin {
    @Inject(method = "setSprinting", at = @At("HEAD"), cancellable = true)
    private void combatprototype$blockSprint(boolean sprinting, CallbackInfo ci) {
        if (sprinting && (Object) this instanceof Player player && (ChargeControl.isCharging(player) || AttackWindup.restrictsSprint(player))) ci.cancel();
    }
}
