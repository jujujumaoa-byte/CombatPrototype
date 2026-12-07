package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.input.DerivedActions;
import dev.combatprototype.input.DerivedTap;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.state.ChargeKind;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Lets a held first press remain an ordinary sword charge, while reserving a short release for a pair. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class TimeStopSwordTap {
    private static final Map<UUID, DerivedTap> PENDING = new HashMap<>();

    private static boolean valid(DerivedTap tap) {
        var player = tap.player;
        return ChargeControl.validPosture(player) && !player.isRemoved() && !player.isShiftKeyDown()
                && !CombatStatus.blocksActions(player) && !StunManager.isStunned(player) && player.containerMenu == player.inventoryMenu
                && tap.matches(player, TimeStopManager.sourceId(player));
    }
    public static boolean waitingForRelease(ServerPlayer p) {
        var first = PENDING.get(p.getUUID());
        return first != null && first.player == p && !first.released() && valid(first);
    }
    public static boolean press(ServerPlayer p, long token, long nanos) {
        if (p.connection == null || p.connection.getConnection().channel() == null
                || !p.connection.hasChannel(DerivedSkillInputPayload.TYPE) || p.isShiftKeyDown()
                || WeaponClassifier.classify(p.getMainHandItem()) != ChargeKind.SWORD) { cancel(p); return false; }
        var first = PENDING.remove(p.getUUID());
        if (first != null && first.player == p && first.released() && valid(first)) {
            if (first.inWindow(nanos) && TimeStopOrdinaryAttack.canPair(first)) {
                if (DerivedActions.reserve(p)) {
                    try { SusanooManager.start(p, first.source, true, token); }
                    finally { DerivedActions.release(p); }
                }
                return true;
            }
        }
        UUID source = TimeStopManager.sourceId(p);
        if (source != null && ChargeControl.validPosture(p) && !CombatStatus.blocksActions(p) && !StunManager.isStunned(p))
            PENDING.put(p.getUUID(), new DerivedTap(p, source, token, nanos));
        return false;
    }
    public static void releaseTap(ServerPlayer p, long token) {
        var first = PENDING.get(p.getUUID());
        if (first == null || first.player != p || first.sequence != token) return;
        if (valid(first)) first.release(p, token);
        else PENDING.remove(p.getUUID(), first);
    }
    public static void cancel(ServerPlayer p) {
        var first = PENDING.get(p.getUUID());
        if (first != null && first.player == p) PENDING.remove(p.getUUID(), first);
    }
    public static void cancel(ServerPlayer p, long token) {
        var first = PENDING.get(p.getUUID());
        if (first != null && first.player == p && first.sequence == token) PENDING.remove(p.getUUID(), first);
    }
    public static void equipment(ServerPlayer p) {
        var first = PENDING.get(p.getUUID());
        if (first != null && !first.equipmentMatches(p)) PENDING.remove(p.getUUID(), first);
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        PENDING.values().removeIf(first -> !valid(first) || first.released() && !TimeStopOrdinaryAttack.canPair(first));
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { PENDING.remove(e.getEntity().getUUID()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { PENDING.remove(e.getEntity().getUUID()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) { PENDING.clear(); }
    private TimeStopSwordTap() {}
}
