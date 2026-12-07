package dev.combatprototype.attack;

import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.Event;

/** Read-only logic callback. No target selection, damage or presentation is delegated to observers. */
public final class ManualMeleeResolvedEvent extends Event {
    public final ServerPlayer player;
    public final long actionId;
    public final String kind;
    public final Set<UUID> damagedCores;
    public final boolean counterConsumed;
    public ManualMeleeResolvedEvent(ServerPlayer player,long actionId,String kind,Set<UUID> damagedCores,boolean counterConsumed){
        this.player=player;this.actionId=actionId;this.kind=kind;this.damagedCores=Set.copyOf(damagedCores);this.counterConsumed=counterConsumed;
    }
}
