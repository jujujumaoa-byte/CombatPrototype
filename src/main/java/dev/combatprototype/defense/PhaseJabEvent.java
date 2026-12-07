package dev.combatprototype.defense;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;

/** An observation of the committed server motion. Combat resolution owns the landing point. */
public final class PhaseJabEvent extends Event {
    public enum Stage { DEPART, STRIKE, BRAKE }
    public final ServerPlayer player;
    public final Stage stage;
    public final Vec3 position;
    public final float yaw;
    public PhaseJabEvent(ServerPlayer player,Stage stage,Vec3 position,float yaw) {
        this.player=player; this.stage=stage; this.position=position; this.yaw=yaw;
    }
}
