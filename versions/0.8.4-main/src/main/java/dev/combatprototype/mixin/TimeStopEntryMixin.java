package dev.combatprototype.mixin;

import dev.combatprototype.defense.TimeStopManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe only complete, world-indexed entities; constructors and chunk loading cannot start a scan. */
@Mixin(Entity.class)
abstract class TimeStopEntryMixin {
    @Inject(method = "setPos(DDD)V", at = @At("RETURN"))
    private void combatprototype$enteredAtPosition(double x, double y, double z, CallbackInfo ci) { observe(); }
    @Inject(method = "move", at = @At("RETURN"))
    private void combatprototype$enteredAfterMove(MoverType type, Vec3 motion, CallbackInfo ci) { observe(); }
    private void observe() {
        Entity entity = (Entity)(Object)this;
        if (!entity.level().isClientSide && entity.isAddedToLevel()) TimeStopManager.observe(entity);
    }
}
