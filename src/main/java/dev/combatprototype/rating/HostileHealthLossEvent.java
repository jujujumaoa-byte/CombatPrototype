package dev.combatprototype.rating;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.neoforged.bus.api.Event;

public final class HostileHealthLossEvent extends Event {
    public final ServerPlayer player;
    public final long eventId;
    public final DamageSource source;
    public final double healthLost, maxHealth;

    HostileHealthLossEvent(ServerPlayer player, long eventId, DamageSource source, double healthLost, double maxHealth) {
        this.player = player;
        this.eventId = eventId;
        this.source = source;
        this.healthLost = healthLost;
        this.maxHealth = maxHealth;
    }
}
