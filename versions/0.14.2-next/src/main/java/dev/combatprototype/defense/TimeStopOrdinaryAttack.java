package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.input.DerivedInputReceipt;
import dev.combatprototype.input.DerivedTap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** A released ordinary press stays bound to its original hand and time-stop instance. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class TimeStopOrdinaryAttack {
    private static final int DELAY_TICKS = 20;
    private static final Map<UUID, Pending> ATTACKS = new HashMap<>();

    private static final class Pending {
        final DerivedTap input;
        final int target;
        final long due;
        final CombatAim.Direction aim;
        boolean queued;

        Pending(DerivedTap input, int target, long releasedAt) {
            this.input = input;
            this.target = target;
            due = releasedAt + DELAY_TICKS;
            aim = CombatAim.current(input.player);
        }
    }

    public static boolean defer(ServerPlayer player, long token, int target) {
        return defer(player, token, target, ParryManager.clock(player));
    }

    public static boolean defer(ServerPlayer player, long token, int target, long releasedAt) {
        UUID source = TimeStopManager.sourceId(player);
        if (source == null) return false;
        if (!available(player)) return true;
        var first = ATTACKS.get(player.getUUID());
        if (first == null || !first.input.matches(player, source)) {
            ATTACKS.put(player.getUUID(), new Pending(new DerivedTap(player, source, token, 0), target, releasedAt));
        }
        return true;
    }

    public static boolean canPair(DerivedTap tap) {
        var first = ATTACKS.get(tap.player.getUUID());
        return first != null && first.input.player == tap.player && first.input.sequence == tap.sequence
                && first.input.source.equals(tap.source) && ParryManager.clock(tap.player) <= first.due;
    }

    public static void cancel(ServerPlayer player, long token) {
        var first = ATTACKS.get(player.getUUID());
        if (first != null && first.input.player == player && first.input.sequence == token)
            ATTACKS.remove(player.getUUID(), first);
    }

    public static void cancel(ServerPlayer player) {
        var first = ATTACKS.get(player.getUUID());
        if (first != null) cancel(player, first.input.sequence);
    }

    public static boolean isWaiting(ServerPlayer player) {
        var first = ATTACKS.get(player.getUUID());
        return first != null && first.input.player == player;
    }

    static void stopEnded(ServerPlayer player, UUID source) {
        var first = ATTACKS.get(player.getUUID());
        if (first != null && first.input.player == player && first.input.source.equals(source))
            ATTACKS.remove(player.getUUID(), first);
    }

    public static void checkEquipment(ServerPlayer player) {
        var first = ATTACKS.get(player.getUUID());
        if (first != null && !first.input.equipmentMatches(player)) ATTACKS.remove(player.getUUID(), first);
    }

    private static boolean available(ServerPlayer player) {
        return !player.isRemoved() && ChargeControl.validPosture(player) && !StunManager.isStunned(player)
                && !CombatStatus.blocksActions(player) && player.containerMenu == player.inventoryMenu;
    }

    private static boolean valid(Pending first) {
        var player = first.input.player;
        return available(player) && first.input.matches(player, TimeStopManager.sourceId(player));
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void tick(ServerTickEvent.Post event) {
        for (var first : new ArrayList<>(ATTACKS.values())) {
            var player = first.input.player;
            var key = player.getUUID();
            if (!valid(first)) {
                ATTACKS.remove(key, first);
            } else if (!first.queued && ParryManager.clock(player) >= first.due) {
                first.queued = true;
                // Let any second press already received by the connection win at the boundary.
                DerivedInputReceipt.enqueueExpiration(player.server, ignored -> {
                    if (!ATTACKS.remove(key, first) || !valid(first)) return;
                    CombatAim.run(player, first.aim, () -> AttackWindup.executeOrdinary(player, first.target));
                });
            }
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) { ATTACKS.clear(); }

    private TimeStopOrdinaryAttack() {}
}
