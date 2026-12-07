package dev.combatprototype.defense;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;

/** Logic-only notification after one accepted, safely moved micro dodge. No renderer is installed. */
public final class MicroDodgeEvent extends Event {
    public final ServerPlayer player;
    public final long token, serverTick;
    public final Vec3 from, to;
    public final boolean crossedTarget;
    public final int protectionTicks, cooldownTicks;

    public MicroDodgeEvent(ServerPlayer player, long token, long serverTick, Vec3 from, Vec3 to,
                           int protectionTicks, int cooldownTicks) {
        this(player,token,serverTick,from,to,protectionTicks,cooldownTicks,false);
    }
    public MicroDodgeEvent(ServerPlayer player, long token, long serverTick, Vec3 from, Vec3 to,
                           int protectionTicks, int cooldownTicks, boolean crossedTarget) {
        this.crossedTarget = crossedTarget;
        this.player = player; this.token = token; this.serverTick = serverTick;
        this.from = from; this.to = to; this.protectionTicks = protectionTicks; this.cooldownTicks = cooldownTicks;
    }
}
