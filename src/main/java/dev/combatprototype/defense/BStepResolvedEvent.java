package dev.combatprototype.defense;

import dev.combatprototype.threat.ThreatEvent;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.Event;

public final class BStepResolvedEvent extends Event {
    private final ServerPlayer player;
    private final long stepToken;
    private final ThreatEvent.Avoidance proof;

    BStepResolvedEvent(ServerPlayer player, long stepToken, ThreatEvent.Avoidance proof) {
        this.player = player;
        this.stepToken = stepToken;
        this.proof = proof;
    }

    public ServerPlayer player() { return player; }
    public long stepToken() { return stepToken; }
    public ThreatEvent.Key key() { return proof.key(); }
    public ThreatEvent.Avoidance proof() { return proof; }
}
