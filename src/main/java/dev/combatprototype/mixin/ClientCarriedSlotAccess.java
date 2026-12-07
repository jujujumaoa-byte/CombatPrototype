package dev.combatprototype.mixin;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MultiPlayerGameMode.class)
public interface ClientCarriedSlotAccess {
    @Invoker("ensureHasSentCarriedItem")
    void combatprototype$syncCarriedSlot();
}
