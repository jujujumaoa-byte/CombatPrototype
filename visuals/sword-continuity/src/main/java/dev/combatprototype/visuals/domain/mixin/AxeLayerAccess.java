package dev.combatprototype.visuals.domain.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

@Pseudo
@Mixin(targets="com.huaxiaosheng.spapacks.anim.graph.Plan$Layer",remap=false)
public interface AxeLayerAccess {
    @Accessor("action") String cspr$action();
}
