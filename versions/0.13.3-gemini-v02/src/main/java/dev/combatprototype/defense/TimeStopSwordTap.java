package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.input.DerivedActions;
import dev.combatprototype.input.DerivedInputReceipt;
import dev.combatprototype.input.DerivedTap;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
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
    private static final class Pending {
        final DerivedTap tap;
        int target;
        boolean expirationQueued;
        Pending(DerivedTap tap) { this.tap = tap; }
    }
    private static final Map<UUID, Pending> PENDING = new HashMap<>();

    private static boolean valid(Pending p) {
        var player = p.tap.player;
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.isShiftKeyDown()
                && !CombatStatus.blocksActions(player) && !StunManager.isStunned(player) && player.containerMenu == player.inventoryMenu
                && p.tap.matches(player, TimeStopManager.sourceId(player));
    }
    public static boolean waitingForRelease(ServerPlayer p) {
        var first = PENDING.get(p.getUUID());
        return first != null && first.tap.player == p && !first.tap.released() && valid(first);
    }
    public static boolean press(ServerPlayer p, long token, long nanos) {
        if (p.connection == null || p.connection.getConnection().channel() == null
                || !p.connection.hasChannel(DerivedSkillInputPayload.TYPE) || p.isShiftKeyDown()
                || WeaponClassifier.classify(p.getMainHandItem()) != ChargeKind.SWORD) { cancel(p); return false; }
        var first = PENDING.remove(p.getUUID());
        if (first != null && first.tap.player == p && first.tap.released() && valid(first)) {
            if (first.tap.inWindow(nanos)) {
                if (DerivedActions.reserve(p)) {
                    try { SusanooManager.start(p, first.tap.source, true, token); }
                    finally { DerivedActions.release(p); }
                }
                return true;
            }
            if (AttackWindup.ordinary(p, first.tap.sequence, first.target)) return true;
        }
        UUID source = TimeStopManager.sourceId(p);
        if (source != null && !CombatStatus.blocksActions(p) && !StunManager.isStunned(p))
            PENDING.put(p.getUUID(), new Pending(new DerivedTap(p, source, token, nanos)));
        return false;
    }
    public static boolean buffer(ServerPlayer p, long token, int target, long nanos) {
        var first = PENDING.get(p.getUUID());
        if (first == null || first.tap.player != p || first.tap.sequence != token) return false;
        if (!valid(first) || !first.tap.inWindow(nanos)) { PENDING.remove(p.getUUID(), first); return false; }
        if (!first.tap.release(p, token)) return false;
        first.target = target;
        return true;
    }
    public static void cancel(ServerPlayer p) {
        var first = PENDING.get(p.getUUID());
        if (first != null && first.tap.player == p) PENDING.remove(p.getUUID(), first);
    }
    public static void cancel(ServerPlayer p, long token) {
        var first = PENDING.get(p.getUUID());
        if (first != null && first.tap.player == p && first.tap.sequence == token) PENDING.remove(p.getUUID(), first);
    }
    public static void equipment(ServerPlayer p) {
        var first = PENDING.get(p.getUUID());
        if (first != null && !first.tap.equipmentMatches(p)) PENDING.remove(p.getUUID(), first);
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        long now = System.nanoTime();
        for (var first : new ArrayList<>(PENDING.values())) {
            var player = first.tap.player;
            var key = player.getUUID();
            if (!valid(first)) { PENDING.remove(key, first); continue; }
            if (!first.tap.released() || first.tap.inWindow(now) || first.expirationQueued) continue;
            first.expirationQueued = true;
            DerivedInputReceipt.enqueueExpiration(player.server, receipt -> {
                first.expirationQueued = false;
                if (PENDING.get(key) == first && valid(first) && !first.tap.inWindow(receipt) && PENDING.remove(key, first))
                    AttackWindup.ordinary(player, first.tap.sequence, first.target);
            });
        }
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { PENDING.remove(e.getEntity().getUUID()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { PENDING.remove(e.getEntity().getUUID()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) { PENDING.clear(); }
    private TimeStopSwordTap() {}
}
