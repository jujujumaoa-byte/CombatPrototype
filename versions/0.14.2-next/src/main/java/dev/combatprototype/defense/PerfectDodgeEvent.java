package dev.combatprototype.defense;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.Event;

/** Read-only feedback after a verified, deduplicated dodge; listeners must not grant gameplay rewards. */
public final class PerfectDodgeEvent extends Event {
    public enum Evidence { INTERCEPTED_DAMAGE, VIRTUAL_MELEE, PROJECTILE_SEGMENT }
    public final ServerPlayer player;
    public final Entity attacker;
    public final long attackId,windowStarted;
    public final Evidence evidence;
    public PerfectDodgeEvent(ServerPlayer player,Entity attacker,long attackId,long windowStarted,Evidence evidence){
        this.player=player;this.attacker=attacker;this.attackId=attackId;this.windowStarted=windowStarted;this.evidence=evidence;
    }
}
