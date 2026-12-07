package dev.combatprototype.input;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.CombatDiagnostics;
import dev.combatprototype.attack.PunchPrototype;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.DerivedSkillInput;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.input.PhysicalInputSequence.Route;
import dev.combatprototype.network.AxeDefenseInputPayload;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.network.InputContextInvalidationPayload;
import dev.combatprototype.network.NativeUseInputPayload;
import dev.combatprototype.network.OwnerPresentationReceipts;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.network.PhaseDashInputPayload;
import dev.combatprototype.state.ChargeKind;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEquipmentChangeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/** Common server-thread ingress for native, aimed and direct combat routes. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class ServerInputArbiter {
    public enum NativeFallback { NONE, PARRY, AXE }

    private static final Map<ServerGamePacketListenerImpl, State> CONNECTIONS = new IdentityHashMap<>();
    private static final long NATIVE_PROBE_TICKS = 20;
    private static final int DIRECTION_KEYS = PunchPrototype.FORWARD_KEY | PunchPrototype.BACK_KEY
            | PunchPrototype.LEFT_KEY | PunchPrototype.RIGHT_KEY;

    private static final class State {
        final PhysicalInputSequence<Context> inputs = new PhysicalInputSequence<>();
        long clientContextBoundary;
        boolean clientContextBlocked;
        NativeProbe nativeProbe;
    }

    private record Context(ServerPlayer player, ServerLevel level, int slot, ItemStack main, ItemStack offhand,
                           boolean frozen, boolean modifier) {
        Context(ServerPlayer player) {
            this(player, false);
        }

        Context(ServerPlayer player, boolean modifier) {
            this(player, player.serverLevel(), player.getInventory().selected, player.getMainHandItem().copy(),
                    player.getOffhandItem().copy(), EntityFreezeManager.isFrozen(player), modifier);
        }

        boolean matches(ServerPlayer current) {
            return player == current && level == current.serverLevel() && frozen == EntityFreezeManager.isFrozen(current)
                    && (modifier || slot == current.getInventory().selected && ItemStack.matches(main, current.getMainHandItem())
                    && ItemStack.matches(offhand, current.getOffhandItem()));
        }
    }

    private static final class NativeProbe {
        final long token;
        final int targetKind;
        final long target;
        final long started;
        final NativeFallback fallback;
        boolean targetAttempted;
        boolean itemAttempted;
        boolean rejected;

        NativeProbe(ServerPlayer player, NativeUseInputPayload input, NativeFallback fallback) {
            token = input.token();
            targetKind = input.targetKind();
            target = input.target();
            started = player.level().getGameTime();
            this.fallback = fallback;
        }
    }

    private static boolean available(ServerPlayer player, State state) {
        return !state.clientContextBlocked && player.isAlive() && !player.isRemoved() && !player.isSpectator()
                && !StunManager.isStunned(player)
                && player.containerMenu == player.inventoryMenu;
    }

    private static State current(ServerPlayer player) {
        State state = CONNECTIONS.get(player.connection);
        if (state != null) {
            if (!available(player, state)) invalidate(player, state);
            else state.inputs.invalidate(context -> !context.matches(player), (route, press) -> cancel(player, state, route, press));
            var probe = state.nativeProbe;
            if (probe != null && player.level().getGameTime() - probe.started > NATIVE_PROBE_TICKS) {
                state.inputs.cancel(Route.NATIVE_USE, probe.token);
                state.nativeProbe = null;
            }
        }
        return state;
    }

    private static boolean press(ServerPlayer player, Route route, long token) {
        if (player.connection == null) return false;
        State state = current(player);
        if (state == null) {
            state = new State();
            CONNECTIONS.put(player.connection, state);
        }
        if (!state.inputs.reserve(token)) {
            CombatDiagnostics.log("server input player={} id={} route={} rejected=sequence", player.getUUID(), token, route);
            return false;
        }
        if (!available(player, state) || route != Route.PARRY && route != Route.AXE_DEFENSE && EntityFreezeManager.isFrozen(player)) {
            CombatDiagnostics.log("server input player={} id={} route={} rejected=context", player.getUUID(), token, route);
            if (route == Route.PARRY) OwnerPresentationReceipts.rejected(player, "parry_input", "input_context");
            else if (route == Route.NATIVE_USE) OwnerPresentationReceipts.rejected(player, "native_use", "input_context");
            return false;
        }
        if (switch (route) {
            case DIRECT_ATTACK, DIRECT_BACK, MODIFIER, ULTIMATE_SNEAK -> state.inputs.unreleased(route);
            default -> false;
        }) return false;
        state.inputs.start(route, token, new Context(player, route == Route.MODIFIER));
        CombatDiagnostics.log("server input player={} id={} claimed={} slot={}", player.getUUID(), token, route,
                player.getInventory().selected);
        return true;
    }

    private static boolean release(ServerPlayer player, Route route, long token) {
        State state = current(player);
        return state != null && state.inputs.release(route, token);
    }

    private static boolean cancel(ServerPlayer player, Route route, long token) {
        State state = current(player);
        return state != null && state.inputs.cancel(route, token) != null;
    }

    public static boolean charge(ServerPlayer player, ChargeInputPayload input) {
        if ((input.directions() & ~DIRECTION_KEYS) != 0) return false;
        return switch (input.action()) {
            case ChargeInputPayload.START, ChargeInputPayload.SWORD_TAP_START -> press(player, Route.CHARGE, input.token());
            case ChargeInputPayload.RELEASE -> release(player, Route.CHARGE, input.token());
            case ChargeInputPayload.CANCEL -> cancel(player, Route.CHARGE, input.token());
            case ChargeInputPayload.ADJUST -> {
                State state = current(player);
                var press = state == null ? null : state.inputs.matching(Route.CHARGE, input.token());
                yield press != null && press.released() && WeaponClassifier.classify(press.context().main()) == ChargeKind.PUNCH;
            }
            case ChargeInputPayload.KEEP_ALIVE -> {
                State state = current(player);
                var press = state == null ? null : state.inputs.matching(Route.CHARGE, input.token());
                yield press != null && !press.released();
            }
            default -> false;
        };
    }

    public static boolean parry(ServerPlayer player, ParryInputPayload input) {
        return switch (input.action()) {
            case ParryInputPayload.PRESS, ParryInputPayload.COOLDOWN_PRESS -> {
                if (!press(player, Route.PARRY, input.token())) yield false;
                if (!shieldPriority(player)) yield true;
                OwnerPresentationReceipts.rejected(player, "parry_input", "shield_priority");
                yield false;
            }
            case ParryInputPayload.CANCEL -> cancel(player, Route.PARRY, input.token());
            default -> false;
        };
    }

    public static boolean phaseDash(ServerPlayer player, PhaseDashInputPayload input) {
        return switch (input.action()) {
            case PhaseDashInputPayload.PRESS -> press(player, Route.PHASE_DASH, input.token());
            case PhaseDashInputPayload.RELEASE -> release(player, Route.PHASE_DASH, input.token());
            case PhaseDashInputPayload.CANCEL -> cancel(player, Route.PHASE_DASH, input.token());
            default -> false;
        };
    }

    public static boolean derived(ServerPlayer player, DerivedSkillInputPayload input) {
        Route route = switch (input.binding()) {
            case DerivedSkillInputPayload.ATTACK -> Route.DERIVED_ATTACK;
            case DerivedSkillInputPayload.BACK -> Route.DERIVED_BACK;
            case DerivedSkillInputPayload.SNEAK -> Route.DERIVED_SNEAK;
            case DerivedSkillInputPayload.DIRECT_ATTACK -> Route.DIRECT_ATTACK;
            case DerivedSkillInputPayload.DIRECT_BACK -> Route.DIRECT_BACK;
            case DerivedSkillInputPayload.MODIFIER -> Route.MODIFIER;
            case DerivedSkillInputPayload.ULTIMATE_SNEAK -> Route.ULTIMATE_SNEAK;
            default -> null;
        };
        if (route == null) return false;
        return switch (input.action()) {
            case DerivedSkillInputPayload.PRESS -> press(player, route, input.sequence());
            case DerivedSkillInputPayload.RELEASE -> release(player, route, input.sequence());
            case DerivedSkillInputPayload.CANCEL -> cancel(player, route, input.sequence());
            case DerivedSkillInputPayload.COMPLETE -> {
                State state = current(player);
                var press = state == null ? null : state.inputs.matching(Route.ULTIMATE_SNEAK, input.sequence());
                yield route == Route.ULTIMATE_SNEAK && press != null && !press.released();
            }
            default -> false;
        };
    }

    public static boolean axe(ServerPlayer player, AxeDefenseInputPayload input) {
        return switch (input.action()) {
            case AxeDefenseInputPayload.RELEASE, AxeDefenseInputPayload.CANCEL -> cancel(player, Route.AXE_DEFENSE, input.sequence());
            default -> false;
        };
    }

    private static boolean swordAndShield(ServerPlayer player) {
        return WeaponClassifier.classify(player.getMainHandItem()) == ChargeKind.SWORD
                && player.getOffhandItem().canPerformAction(ItemAbilities.SHIELD_BLOCK);
    }

    private static boolean shieldPriority(ServerPlayer player) {
        return CombatConfig.SHIELD_PRIORITY.get() && swordAndShield(player)
                && !EntityFreezeManager.isFrozen(player) && !CombatStatus.isPhased(player) && !CombatStatus.isOrdinaryPhased(player);
    }

    private static NativeFallback nativeFallback(ServerPlayer player, int targetKind) {
        if (player.isUsingItem() || CombatStatus.blocksActions(player) || AttackWindup.committed(player)) return NativeFallback.NONE;
        if (AxeDefense.isAxe(player.getMainHandItem()) && player.connection.hasChannel(AxeDefenseInputPayload.TYPE))
            return NativeFallback.AXE;
        if (targetKind != NativeUseInputPayload.AIR && !CombatConfig.SHIELD_PRIORITY.get()
                && swordAndShield(player) && !player.isShiftKeyDown()) return NativeFallback.PARRY;
        return NativeFallback.NONE;
    }

    public static void beginNativeUse(ServerPlayer player, NativeUseInputPayload input) {
        if (input.targetKind() < NativeUseInputPayload.BLOCK || input.targetKind() > NativeUseInputPayload.AIR
                || input.fallback() != null || input.axeFallback() || !press(player, Route.NATIVE_USE, input.token())) return;
        State state = CONNECTIONS.get(player.connection);
        state.nativeProbe = null;
        NativeFallback fallback = nativeFallback(player, input.targetKind());
        if (fallback != NativeFallback.NONE) state.nativeProbe = new NativeProbe(player, input, fallback);
        else state.inputs.cancel(Route.NATIVE_USE, input.token());
    }

    public static NativeFallback finishNativeUse(ServerPlayer player, NativeUseInputPayload input) {
        State state = current(player);
        NativeProbe probe = state == null ? null : state.nativeProbe;
        if (probe == null || probe.token != input.token()) return NativeFallback.NONE;
        state.nativeProbe = null;
        var press = state.inputs.cancel(Route.NATIVE_USE, input.token());
        boolean attempted = probe.targetKind == NativeUseInputPayload.AIR ? probe.itemAttempted : probe.targetAttempted;
        if (press == null || !state.inputs.isNewest(input.token()) || probe.targetKind != input.targetKind()
                || probe.target != input.target() || !attempted || probe.rejected
                || probe.fallback != nativeFallback(player, input.targetKind())) return NativeFallback.NONE;
        var fallback = input.fallback();
        if (probe.fallback == NativeFallback.AXE && input.axeFallback() && fallback == null) {
            state.inputs.start(Route.AXE_DEFENSE, input.token(), press.context());
            return NativeFallback.AXE;
        }
        if (probe.fallback == NativeFallback.PARRY && !input.axeFallback()
                && fallback != null && fallback.token() == input.token() && fallback.clientGameTick() >= 0
                && (fallback.action() == ParryInputPayload.PRESS || fallback.action() == ParryInputPayload.COOLDOWN_PRESS)) {
            state.inputs.start(Route.PARRY, input.token(), press.context());
            return NativeFallback.PARRY;
        }
        return NativeFallback.NONE;
    }

    public static boolean nativeTerminal(ServerPlayer player) {
        State state = CONNECTIONS.get(player.connection);
        return state != null && state.nativeProbe != null && state.nativeProbe.rejected;
    }

    public static void targetResult(ServerPlayer player, int kind, long target, InteractionResult result) {
        State state = CONNECTIONS.get(player.connection);
        var probe = state == null ? null : state.nativeProbe;
        if (probe == null) return;
        boolean matchingTarget = probe.targetKind == kind && probe.target == target;
        boolean observe = result != InteractionResult.PASS && matchingTarget && observableNativeResult(state, probe);
        if (matchingTarget) probe.targetAttempted = true;
        else probe.rejected = true;
        if (result != InteractionResult.PASS) probe.rejected = true;
        CombatDiagnostics.log("server native input player={} id={} target_kind={} target={} result={}",
                player.getUUID(), probe.token, kind, target, result);
        if (observe) publishNativeResult(player, kind == NativeUseInputPayload.BLOCK ? "native_block_use" : "native_entity_use", result);
    }

    public static void itemResult(ServerPlayer player, InteractionHand hand, InteractionResult result) {
        State state = CONNECTIONS.get(player.connection);
        var probe = state == null ? null : state.nativeProbe;
        if (probe == null) return;
        boolean observe = result != InteractionResult.PASS && probe.targetKind == NativeUseInputPayload.AIR && hand == InteractionHand.MAIN_HAND
                && observableNativeResult(state, probe);
        if (hand == InteractionHand.MAIN_HAND) probe.itemAttempted = true;
        if (result != InteractionResult.PASS) probe.rejected = true;
        CombatDiagnostics.log("server native input player={} id={} hand={} result={}", player.getUUID(), probe.token, hand, result);
        if (observe) publishNativeResult(player, "native_item_use", result);
    }

    private static boolean observableNativeResult(State state, NativeProbe probe) {
        return !probe.rejected && state.inputs.isNewest(probe.token) && state.inputs.matching(Route.NATIVE_USE, probe.token) != null;
    }

    private static void publishNativeResult(ServerPlayer player, String actionId, InteractionResult result) {
        if (result.consumesAction()) OwnerPresentationReceipts.accepted(player, actionId);
        else if (result == InteractionResult.FAIL) OwnerPresentationReceipts.rejected(player, actionId, "unknown");
    }

    public static void checkContext(ServerPlayer player) {
        current(player);
    }

    public static void updateClientContext(ServerPlayer player, InputContextInvalidationPayload input) {
        if (input.boundary() <= 0 || player.connection == null) return;
        State state = CONNECTIONS.computeIfAbsent(player.connection, connection -> new State());
        if (input.boundary() <= state.clientContextBoundary) return;
        state.clientContextBoundary = input.boundary();
        state.clientContextBlocked = input.blocked();
        state.inputs.invalidateThrough(input.boundary(), (route, press) -> cancel(player, state, route, press));
        AttackWindup.invalidateInputsThrough(player, input.boundary());
        if (input.blocked()) FinisherManager.cancelRoutedInputThrough(player, input.boundary());
        CombatDiagnostics.log("server input player={} invalidated_through={} client_blocked={}",
                player.getUUID(), input.boundary(), input.blocked());
    }

    private static void invalidate(ServerPlayer player, State state) {
        state.inputs.invalidate(context -> true, (route, press) -> cancel(player, state, route, press));
        AttackWindup.invalidateInputsThrough(player, Long.MAX_VALUE);
    }

    public static void emergencyBoundary(ServerPlayer player) {
        if (!player.server.isSameThread()) return;
        State state = CONNECTIONS.get(player.connection);
        if (state != null) invalidate(player, state);
        else AttackWindup.invalidateInputsThrough(player, Long.MAX_VALUE);
    }

    private static void clearRoutes(ServerPlayer player) {
        State state = CONNECTIONS.get(player.connection);
        if (state != null) {
            state.inputs.clear();
            state.nativeProbe = null;
        }
    }

    private static void cancel(ServerPlayer player, State state, Route route, PhysicalInputSequence.Press<Context> press) {
        if (route == Route.NATIVE_USE && state.nativeProbe != null) state.nativeProbe.rejected = true;
        if (press.context().player() != player || player.isRemoved()) return;
        long token = press.token();
        switch (route) {
            case CHARGE -> ChargeManager.handle(player, new ChargeInputPayload(token, ChargeInputPayload.CANCEL, -1));
            case PARRY -> ParryManager.handle(player, new ParryInputPayload(token, ParryInputPayload.CANCEL, 0));
            case PHASE_DASH -> PhaseDashManager.handle(player, new PhaseDashInputPayload(token, PhaseDashInputPayload.CANCEL, 0, 0));
            case DERIVED_ATTACK, DERIVED_BACK, DERIVED_SNEAK, DIRECT_ATTACK, DIRECT_BACK, MODIFIER, ULTIMATE_SNEAK -> {
                byte binding = switch (route) {
                    case DERIVED_BACK -> DerivedSkillInputPayload.BACK;
                    case DERIVED_SNEAK -> DerivedSkillInputPayload.SNEAK;
                    case DIRECT_ATTACK -> DerivedSkillInputPayload.DIRECT_ATTACK;
                    case DIRECT_BACK -> DerivedSkillInputPayload.DIRECT_BACK;
                    case MODIFIER -> DerivedSkillInputPayload.MODIFIER;
                    case ULTIMATE_SNEAK -> DerivedSkillInputPayload.ULTIMATE_SNEAK;
                    default -> DerivedSkillInputPayload.ATTACK;
                };
                DerivedSkillInput.handle(player, new DerivedSkillInputPayload(token, binding, DerivedSkillInputPayload.CANCEL), System.nanoTime());
            }
            case AXE_DEFENSE -> AxeDefense.handle(player, new AxeDefenseInputPayload(token, AxeDefenseInputPayload.CANCEL));
            case NATIVE_USE -> { }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tick(PlayerTickEvent.Pre event) {
        if (event.getEntity() instanceof ServerPlayer player) checkContext(player);
    }

    @SubscribeEvent
    public static void equipment(LivingEquipmentChangeEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) checkContext(player);
    }

    @SubscribeEvent
    public static void container(PlayerContainerEvent.Open event) {
        if (event.getEntity() instanceof ServerPlayer player) checkContext(player);
    }

    @SubscribeEvent
    public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clearRoutes(player);
    }

    @SubscribeEvent
    public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) {
        if (!event.isCanceled() && event.getEntity() instanceof ServerPlayer player) {
            State state = CONNECTIONS.get(player.connection);
            if (state != null) invalidate(player, state);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) {
        if (!event.isCanceled() && event.getEntity() instanceof ServerPlayer player) clearRoutes(player);
    }

    @SubscribeEvent
    public static void clone(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer player) clearRoutes(player);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) CONNECTIONS.remove(player.connection);
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent event) {
        CONNECTIONS.clear();
    }

    private ServerInputArbiter() {}
}
