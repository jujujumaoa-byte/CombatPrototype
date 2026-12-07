package dev.combatprototype.visuals.domain.mixin;
import net.minecraft.client.model.AgeableListModel;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
@Mixin(AgeableListModel.class)
public interface ImpactAgeableParts {
    @Invoker("headParts") Iterable<ModelPart> impactHeads();
    @Invoker("bodyParts") Iterable<ModelPart> impactBody();
}
