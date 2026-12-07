package dev.combatprototype.defense;

import dev.combatprototype.threat.ThreatEvent;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.Event;

public final class BasicParryResolvedEvent extends Event {
    public static final String RED_EYE_ADAPTER = "combatprototype/red_eye_control";

    public sealed interface Evidence permits Hit, RedEyeControl {}
    public record Hit(long contactId, UUID attacker, UUID directEntity, @Nullable ThreatEvent.Key nativeThreat) implements Evidence {}
    public record RedEyeControl(ThreatEvent.Key threat, UUID originalAttacker, UUID confrontation) implements Evidence {}

    private final ServerPlayer player;
    private final long tick;
    private final Evidence evidence;

    BasicParryResolvedEvent(ServerPlayer player, long tick, Evidence evidence) {
        this.player = player;
        this.tick = tick;
        this.evidence = evidence;
    }

    public ServerPlayer player() { return player; }
    public long tick() { return tick; }
    public Evidence evidence() { return evidence; }
}
