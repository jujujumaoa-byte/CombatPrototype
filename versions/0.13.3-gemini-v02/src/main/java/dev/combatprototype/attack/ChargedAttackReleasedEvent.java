package dev.combatprototype.attack;
import dev.combatprototype.state.ChargeKind;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.Event;
/** Server integration point; consumed input is already removed before listeners execute. */
public final class ChargedAttackReleasedEvent extends Event {
    private final ServerPlayer player;
    private final ChargeKind kind;
    private final int chargedTicks;
    private final long token;
    private final boolean blackFlash;
    private final float releaseYaw;
    private boolean handled;
    public ChargedAttackReleasedEvent(ServerPlayer player, ChargeKind kind, int chargedTicks) {
        this(player, kind, chargedTicks, 0);
    }
    public ChargedAttackReleasedEvent(ServerPlayer player, ChargeKind kind, int chargedTicks, long token) {
        this(player, kind, chargedTicks, token, false);
    }
    public ChargedAttackReleasedEvent(ServerPlayer player, ChargeKind kind, int chargedTicks, long token, boolean blackFlash) {
        this.player = player; this.kind = kind; this.chargedTicks = chargedTicks;
        this.token = token;
        this.blackFlash = blackFlash && kind == ChargeKind.PUNCH;
        this.releaseYaw = player.getYRot();
    }
    public ServerPlayer player() { return player; }
    public ChargeKind kind() { return kind; }
    public int chargedTicks() { return chargedTicks; }
    public long token() { return token; }
    public boolean blackFlash() { return blackFlash; }
    public float releaseYaw() { return releaseYaw; }
    public void markHandled() { handled = true; }
    public boolean isHandled() { return handled; }
}
