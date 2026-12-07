package dev.combatprototype.finisher;

import dev.combatprototype.network.FinisherStatePayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.Event;

/** The exact registered payload is the stable logic/presentation contract. Observers never apply health changes. */
public final class FinisherTimelineEvent extends Event {
    private final ServerPlayer player;
    private final FinisherStatePayload data;
    public FinisherTimelineEvent(ServerPlayer player,FinisherStatePayload data){this.player=player;this.data=data;}
    public ServerPlayer player(){return player;}
    public FinisherStatePayload data(){return data;}
}
