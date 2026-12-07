package dev.combatprototype.crossbow;

import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.Event;

/** Logic-only server hook. No markers, sounds, models or rendering are installed by this module. */
public final class CrossbowLockEvent extends Event {
    public enum Stage { LOCK, RELEASE, CANCEL }
    private final ServerPlayer player;
    private final long token;
    private final Stage stage;
    private final List<UUID> targets;
    private final int arrows;
    public CrossbowLockEvent(ServerPlayer player,long token,Stage stage,List<UUID> targets,int arrows) {
        this.player=player;this.token=token;this.stage=stage;this.targets=List.copyOf(targets);this.arrows=arrows;
    }
    public ServerPlayer player(){return player;}
    public long token(){return token;}
    public Stage stage(){return stage;}
    public List<UUID> targets(){return targets;}
    public int arrows(){return arrows;}
}
