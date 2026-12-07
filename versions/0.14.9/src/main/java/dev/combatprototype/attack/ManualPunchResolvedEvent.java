package dev.combatprototype.attack;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.Event;

/** Logic-only once-per-release result. Presentation must not apply damage or rewards again. */
public final class ManualPunchResolvedEvent extends Event {
    private final ServerPlayer player;
    private final long token;
    private final boolean blackFlash, rewarded;
    private final int effectiveTargets;
    public ManualPunchResolvedEvent(ServerPlayer player, long token, boolean blackFlash, int effectiveTargets, boolean rewarded) {
        this.player = player; this.token = token; this.blackFlash = blackFlash; this.effectiveTargets = effectiveTargets; this.rewarded = rewarded;
    }
    public ServerPlayer player() { return player; }
    public long token() { return token; }
    public boolean blackFlash() { return blackFlash; }
    public int effectiveTargets() { return effectiveTargets; }
    public boolean rewarded() { return rewarded; }
}
