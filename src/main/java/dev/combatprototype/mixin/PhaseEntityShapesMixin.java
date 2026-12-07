package dev.combatprototype.mixin;

import dev.combatprototype.defense.CombatStatus;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.EntityGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** This query is shared by Entity.move and the server's acceptance of player movement packets. */
@Mixin(EntityGetter.class)
interface PhaseEntityShapesMixin {
    @Inject(method = "getEntityCollisions", at = @At("HEAD"), cancellable = true)
    private void combatprototype$skipCollidingEntities(Entity moving, AABB box, CallbackInfoReturnable<List<VoxelShape>> cir) {
        if (moving != null && CombatStatus.isIntangible(moving)) cir.setReturnValue(List.of());
    }

    @ModifyArg(method = "getEntityCollisions", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/EntityGetter;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"), index = 2)
    private Predicate<Entity> combatprototype$skipPhasedShape(Predicate<Entity> original) {
        return original.and(entity -> !CombatStatus.isIntangible(entity));
    }
}
