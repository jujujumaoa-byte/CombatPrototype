package dev.combatprototype.client;

import dev.combatprototype.network.FinisherStatePayload;
import net.neoforged.bus.api.Event;

/** Client-side validated milestone for future renderers. Has no animation or health implementation. */
public final class ClientFinisherTimelineEvent extends Event {
    private final FinisherStatePayload data;
    public ClientFinisherTimelineEvent(FinisherStatePayload data){this.data=data;}
    public FinisherStatePayload data(){return data;}
}
