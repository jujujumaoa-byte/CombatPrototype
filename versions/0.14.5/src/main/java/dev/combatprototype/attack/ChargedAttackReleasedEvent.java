package dev.combatprototype.attack;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.state.ChargeKind;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.Event;
/** Server integration point; consumed input is already removed before listeners execute. */
public final class ChargedAttackReleasedEvent extends Event {
    public enum Source { CHARGED, PERFECT_DODGE }

    private final ServerPlayer player;
    private final ChargeKind kind;
    private final int chargedTicks;
    private final long token;
    private final boolean blackFlash;
    private final Source source;
    private final float releaseYaw;
    private final boolean cameraAim;
    private boolean handled;
    public ChargedAttackReleasedEvent(ServerPlayer player, ChargeKind kind, int chargedTicks) {
        this(player, kind, chargedTicks, 0);
    }
    public ChargedAttackReleasedEvent(ServerPlayer player, ChargeKind kind, int chargedTicks, long token) {
        this(player, kind, chargedTicks, token, false);
    }
    public ChargedAttackReleasedEvent(ServerPlayer player, ChargeKind kind, int chargedTicks, long token, boolean blackFlash) {
        this(player, kind, chargedTicks, token, blackFlash, Source.CHARGED, CombatAim.yaw(player));
    }
    private ChargedAttackReleasedEvent(ServerPlayer player, ChargeKind kind, int chargedTicks, long token,
                                       boolean blackFlash, Source source, float releaseYaw) {
        this.player = player; this.kind = kind; this.chargedTicks = chargedTicks;
        this.token = token;
        this.source = source;
        this.blackFlash = blackFlash && kind == ChargeKind.PUNCH && source == Source.CHARGED;
        this.releaseYaw = releaseYaw;
        cameraAim = CombatAim.current(player) != null;
    }
    static ChargedAttackReleasedEvent perfectDodgePunch(ServerPlayer player, int ticks, long token, float releaseYaw) {
        return new ChargedAttackReleasedEvent(player, ChargeKind.PUNCH, ticks, token, false, Source.PERFECT_DODGE, releaseYaw);
    }
    public ServerPlayer player() { return player; }
    public ChargeKind kind() { return kind; }
    public int chargedTicks() { return chargedTicks; }
    public long token() { return token; }
    public boolean blackFlash() { return blackFlash; }
    public Source source() { return source; }
    public KnockbackSource knockbackSource() {
        if (source == Source.PERFECT_DODGE) return KnockbackSource.CHARGED_FULL;
        if (chargedTicks < ChargeManager.threshold(kind)) return KnockbackSource.NORMAL;
        return blackFlash ? KnockbackSource.BLACK_FLASH : KnockbackSource.CHARGED_FULL;
    }
    public float releaseYaw() { return releaseYaw; }
    boolean cameraAim() { return cameraAim; }
    public void markHandled() { handled = true; }
    public boolean isHandled() { return handled; }
}
