package dev.combatprototype.visuals.domain.mixin;

import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

@Pseudo
@Mixin(targets="com.huaxiaosheng.spapacks.anim.graph.Plan",remap=false)
public interface AxePlanAccess {
    @Accessor("layers") List<?> cspr$layers();
}
