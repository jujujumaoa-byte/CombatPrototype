package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;

@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientFinisherInputHandler {
    public static void acknowledge(long token) {}
    static void committed(long token) {}
    public static void lifecycleReset() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void movement(MovementInputUpdateEvent event) {
        if (event.getEntity() != Minecraft.getInstance().player || !ClientFinisherState.isActive(event.getEntity())) return;
        var input = event.getInput();
        input.forwardImpulse = 0;
        input.leftImpulse = 0;
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.jumping = false;
        event.getEntity().setSprinting(false);
    }

    private ClientFinisherInputHandler() {}
}
