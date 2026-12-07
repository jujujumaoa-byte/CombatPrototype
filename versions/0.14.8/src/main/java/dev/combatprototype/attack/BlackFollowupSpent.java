package dev.combatprototype.attack;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;

public final class BlackFollowupSpent extends Event {
    public final ServerPlayer player;
    public final Vec3 position;
    public BlackFollowupSpent(ServerPlayer player, Vec3 position) {
        this.player=player; this.position=position;
    }
}
