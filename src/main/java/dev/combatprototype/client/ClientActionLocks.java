package dev.combatprototype.client;

import dev.combatprototype.network.ActionLocksPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;

final class ClientActionLocks {
    private static LocalPlayer owner;
    private static ActionLocksPayload locks;

    static void receive(ActionLocksPayload state) {
        owner = Minecraft.getInstance().player;
        locks = state;
    }
    static boolean slashCooldown() {
        return owner != null && owner == Minecraft.getInstance().player && locks.slashCooldown();
    }
    static boolean dashing(Entity entity) {
        return owner != null && owner == entity && owner == Minecraft.getInstance().player && locks.phaseDash();
    }
    static void clear() { owner = null; locks = null; }
    private ClientActionLocks() {}
}
