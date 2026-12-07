package dev.combatprototype.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Minecraft.class)
public interface ClientUseInputAccess {
    @Invoker("startUseItem")
    void combatprototype$startUseItem();
}
