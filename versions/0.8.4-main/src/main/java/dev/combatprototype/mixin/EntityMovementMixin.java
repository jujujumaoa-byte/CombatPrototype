package dev.combatprototype.mixin;

import dev.combatprototype.attack.KnockbackWallCollision;
import java.util.ArrayDeque;
import java.util.Deque;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class EntityMovementMixin {
    @Unique private Deque<KnockbackWallCollision.MoveSample> combatprototype$moveSamples;

    @Inject(method = "move", at = @At("HEAD"))
    private void combatprototype$beforeMove(MoverType type, Vec3 attempted, CallbackInfo ci) {
        Entity entity = (Entity) (Object) this;
        if (combatprototype$moveSamples == null && !KnockbackWallCollision.isTracked(entity)) return;
        if (combatprototype$moveSamples == null) combatprototype$moveSamples = new ArrayDeque<>();
        if (combatprototype$moveSamples.size() > 8) combatprototype$moveSamples.clear();
        combatprototype$moveSamples.push(new KnockbackWallCollision.MoveSample(entity.position(), entity.getBoundingBox(), null));
    }
    @ModifyArg(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"), index = 0)
    private Vec3 combatprototype$sampleActualCollisionInput(Vec3 effectiveMovement) {
        if (combatprototype$moveSamples != null && !combatprototype$moveSamples.isEmpty()) {
            var sample = combatprototype$moveSamples.pop();
            combatprototype$moveSamples.push(new KnockbackWallCollision.MoveSample(sample.position(), sample.box(), effectiveMovement));
        }
        return effectiveMovement;
    }
    @Inject(method = "move", at = @At("RETURN"))
    private void combatprototype$afterMove(MoverType type, Vec3 attempted, CallbackInfo ci) {
        if (combatprototype$moveSamples == null || combatprototype$moveSamples.isEmpty()) return;
        KnockbackWallCollision.MoveSample sample = combatprototype$moveSamples.pop();
        Entity entity = (Entity) (Object) this;
        if (sample.effectiveMovement() != null) KnockbackWallCollision.afterMove(entity, type, sample.effectiveMovement(), sample.box(), sample.position());
        if (combatprototype$moveSamples.isEmpty()) combatprototype$moveSamples = null;
    }
}
