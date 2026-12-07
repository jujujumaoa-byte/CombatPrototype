package dev.combatprototype.attack;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.Event;

/** Logic-only integration point. No animation, visual entities, camera or sounds are created here. */
public final class TimeStopGrabEvent extends Event {
    // WINDUP is an append-only presentation event; it is not a new core wire stage.
    public enum Stage { BEGIN, HIT, END, CANCEL, WINDUP }
    private final ServerPlayer player;
    private final LivingEntity target;
    private final long token, startedTick;
    private final Stage stage;
    private final int hitIndex;
    private final float healthLoss;
    private final String reason;
    private final int windupTicks;
    public TimeStopGrabEvent(ServerPlayer player, LivingEntity target, long token, long startedTick,
                            Stage stage, int hitIndex, float healthLoss, String reason) {
        this(player, target, token, startedTick, stage, hitIndex, healthLoss, reason, 0);
    }
    public TimeStopGrabEvent(ServerPlayer player, LivingEntity target, long token, long startedTick,
                            Stage stage, int hitIndex, float healthLoss, String reason, int windupTicks) {
        this.player = player; this.target = target; this.token = token; this.startedTick = startedTick;
        this.stage = stage; this.hitIndex = hitIndex; this.healthLoss = healthLoss; this.reason = reason;
        this.windupTicks = windupTicks;
    }
    public ServerPlayer player() { return player; }
    public LivingEntity target() { return target; }
    public long token() { return token; }
    public long startedTick() { return startedTick; }
    public Stage stage() { return stage; }
    public int hitIndex() { return hitIndex; }
    public float healthLoss() { return healthLoss; }
    public String reason() { return reason; }
    public int windupTicks() { return windupTicks; }
}
