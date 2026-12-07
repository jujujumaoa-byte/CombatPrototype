package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.SpareRecords;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.EntityFreezeManager;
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

@EventBusSubscriber(modid = CombatMod.ID)
public final class DerivedSkillInput {
    private enum Route { SUSANOO_PHASE, VOID, GARDEN, PACIFY }
    private record Context(Route route, UUID source, SpareRecords.Record record) {}
    private record Pending(Route route, DerivedTap tap) {}
    private static final class Inputs {
        final ServerPlayer player;
        final Map<Byte, Pending> taps = new HashMap<>();
        long last;
        long sneakHeld;
        Inputs(ServerPlayer player) { this.player = player; }
    }
    private static final Map<UUID, Inputs> PLAYERS = new HashMap<>();

    public static void handle(ServerPlayer player, DerivedSkillInputPayload input, long receivedNanos) {
        if (player.isRemoved() || input.sequence() <= 0 || input.binding() < DerivedSkillInputPayload.ATTACK || input.binding() > DerivedSkillInputPayload.SNEAK
                || input.action() < DerivedSkillInputPayload.PRESS || input.action() > DerivedSkillInputPayload.CANCEL) return;
        Inputs state = PLAYERS.compute(player.getUUID(), (id, old) -> old == null || old.player != player ? new Inputs(player) : old);
        if (input.action() == DerivedSkillInputPayload.PRESS) {
            if (input.sequence() <= state.last) return;
            state.last = input.sequence();
            if (!inputAvailable(player)) {
                clearInputs(state);
                return;
            }
        }
        if (input.binding() == DerivedSkillInputPayload.SNEAK) {
            if (input.action() == DerivedSkillInputPayload.PRESS && state.sneakHeld == 0) state.sneakHeld = input.sequence();
            else if (input.action() != DerivedSkillInputPayload.PRESS && state.sneakHeld == input.sequence()) state.sneakHeld = 0;
        }
        if (input.binding() == DerivedSkillInputPayload.ATTACK && SusanooManager.isActorActive(player)) {
            state.taps.remove(input.binding());
            SusanooManager.fireInput(player, input.sequence(), input.action());
            return;
        }
        Pending first = state.taps.get(input.binding());
        if (input.action() != DerivedSkillInputPayload.PRESS) {
            if (first != null && first.tap.sequence == input.sequence()) {
                if (input.action() == DerivedSkillInputPayload.RELEASE) first.tap.release(player, input.sequence());
                else state.taps.remove(input.binding());
            }
            return;
        }
        Context current = context(player, input.binding());
        if (current == null || DerivedActions.preparing(player)) {
            state.taps.remove(input.binding());
            return;
        }
        boolean same = first != null && first.route == current.route && first.tap.matches(player, current.source);
        if (same && !first.tap.released()) return;
        state.taps.remove(input.binding());
        if (!same || !first.tap.inWindow(receivedNanos)) {
            state.taps.put(input.binding(), new Pending(current.route, new DerivedTap(player, current.source, input.sequence(), receivedNanos)));
            return;
        }
        if (!DerivedActions.reserve(player)) return;
        try {
            switch (current.route) {
                case SUSANOO_PHASE -> SusanooManager.start(player, current.source, false, input.sequence());
                case VOID -> DomainSkills.beginVoid(player, current.source);
                case GARDEN -> DomainSkills.beginGarden(player, current.source);
                case PACIFY -> Pacification.apply(player, current.record);
            }
        } finally {
            DerivedActions.release(player);
        }
    }

    private static Context context(ServerPlayer p, byte binding) {
        if (!inputAvailable(p) || !ChargeControl.validPosture(p) || CombatStatus.hasActionSession(p)
                || AttackWindup.committed(p)) return null;
        var stop = TimeStopManager.sourceId(p);
        var phase = EvasiveEffects.snapshot(p);
        UUID phased = phase != null && phase.outcome() == ParryOutcome.PHASE ? phase.source() : null;
        if (binding == DerivedSkillInputPayload.SNEAK) {
            if (ChargeManager.isCharging(p) || stop != null && (p.getMainHandItem().isEmpty()
                    || WeaponClassifier.classify(p.getMainHandItem()) == ChargeKind.SWORD)) return null;
            var record = SpareRecords.aimed(p);
            return record == null ? null : new Context(Route.PACIFY, record.id(), record);
        }
        if (binding == DerivedSkillInputPayload.ATTACK && phased != null
                && WeaponClassifier.classify(p.getMainHandItem()) == ChargeKind.SWORD)
            return new Context(Route.SUSANOO_PHASE, phased, null);
        if (binding != DerivedSkillInputPayload.BACK || !p.getMainHandItem().isEmpty()) return null;
        if (stop != null) return new Context(Route.GARDEN, stop, null);
        return phased == null ? null : new Context(Route.VOID, phased, null);
    }

    public static void checkEquipment(ServerPlayer player) {
        Inputs state = PLAYERS.get(player.getUUID());
        if (state != null && state.player == player) state.taps.values().removeIf(pending -> !pending.tap.equipmentMatches(player));
    }
    public static boolean sneakHeld(ServerPlayer player) {
        if (!inputAvailable(player)) return false;
        if (player.connection == null || player.connection.getConnection().channel() == null
                || !player.connection.hasChannel(DerivedSkillInputPayload.TYPE)) return player.isShiftKeyDown();
        var state = PLAYERS.get(player.getUUID());
        return state != null && state.player == player && state.sneakHeld != 0;
    }

    private static boolean inputAvailable(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && player.containerMenu == player.inventoryMenu
                && !StunManager.isStunned(player) && !EntityFreezeManager.isFrozen(player);
    }

    private static void clearInputs(Inputs state) {
        state.taps.clear();
        state.sneakHeld = 0;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        for (Inputs state : PLAYERS.values()) {
            if (!inputAvailable(state.player)) {
                clearInputs(state);
                continue;
            }
            state.taps.entrySet().removeIf(entry -> {
                var pending = entry.getValue();
                var current = context(state.player, entry.getKey());
                return current == null || current.route != pending.route || !pending.tap.matches(state.player, current.source);
            });
        }
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        var state = PLAYERS.get(e.getEntity().getUUID());
        if (state != null && state.player == e.getEntity()) clearInputs(state);
    }
    @SubscribeEvent public static void clone(PlayerEvent.Clone e) {
        var original = e.getOriginal();
        var state = PLAYERS.get(original.getUUID());
        if (state != null && state.player == original) PLAYERS.remove(original.getUUID());
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { PLAYERS.remove(e.getEntity().getUUID()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) { PLAYERS.clear(); }
    private DerivedSkillInput() {}
}
