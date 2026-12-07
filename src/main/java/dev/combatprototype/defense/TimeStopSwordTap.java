package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.DerivedSkillInput.AttackPair;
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
    private static final Map<UUID, AttackPair> PENDING = new HashMap<>();

    private static boolean valid(DerivedTap tap) {
        var player = tap.player;
        return ChargeControl.validPosture(player) && !player.isRemoved() && !player.isShiftKeyDown()
                && !CombatStatus.blocksActions(player) && !StunManager.isStunned(player) && player.containerMenu == player.inventoryMenu
                && tap.matches(player, TimeStopManager.sourceId(player));
    }
    public static boolean waitingForRelease(ServerPlayer p) {
        var pending = PENDING.get(p.getUUID());
        if (pending == null) return false;
        var first = pending.tap();
        return first.player == p && !first.released() && valid(first);
    }
    public static boolean press(ServerPlayer p, long token, long nanos) {
        if (p.connection == null || p.connection.getConnection().channel() == null
                || !p.connection.hasChannel(DerivedSkillInputPayload.TYPE) || p.isShiftKeyDown()
                || WeaponClassifier.classify(p.getMainHandItem()) != ChargeKind.SWORD) { cancel(p); return false; }
        var pending = PENDING.remove(p.getUUID());
        if (pending != null && pending.tap().player == p && valid(pending.tap()) && pending.tryPair(token, nanos)) return true;
        UUID source = TimeStopManager.sourceId(p);
        if (source != null && ChargeControl.validPosture(p) && !CombatStatus.blocksActions(p) && !StunManager.isStunned(p))
            PENDING.put(p.getUUID(), AttackPair.fromTimeStop(p, source, token, nanos));
        return false;
    }
    public static void releaseTap(ServerPlayer p, long token) {
        var pending = PENDING.get(p.getUUID());
        if (pending == null) return;
        var first = pending.tap();
        if (first.player != p || first.sequence != token) return;
        if (valid(first)) first.release(p, token);
        else PENDING.remove(p.getUUID(), pending);
    }
    public static void cancel(ServerPlayer p) {
        var pending = PENDING.get(p.getUUID());
        if (pending != null && pending.tap().player == p) PENDING.remove(p.getUUID(), pending);
    }
    public static void cancel(ServerPlayer p, long token) {
        var pending = PENDING.get(p.getUUID());
        if (pending != null && pending.tap().player == p && pending.tap().sequence == token) PENDING.remove(p.getUUID(), pending);
    }
    public static void equipment(ServerPlayer p) {
        var pending = PENDING.get(p.getUUID());
        if (pending != null && !pending.equipmentMatches(p)) PENDING.remove(p.getUUID(), pending);
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        PENDING.values().removeIf(pending -> {
            var first = pending.tap();
            return !valid(first) || first.released() && !TimeStopOrdinaryAttack.canPair(first);
        });
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { PENDING.remove(e.getEntity().getUUID()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { PENDING.remove(e.getEntity().getUUID()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) { PENDING.clear(); }
    private TimeStopSwordTap() {}
}
