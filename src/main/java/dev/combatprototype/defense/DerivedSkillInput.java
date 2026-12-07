package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.ability.Ability;
import dev.combatprototype.ability.AbilityRequest;
import dev.combatprototype.ability.AbilityTransaction.Execution;
import dev.combatprototype.ability.AbilityTransactions;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.CombatDiagnostics;
import dev.combatprototype.attack.SpareRecords;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.input.DerivedActions;
import dev.combatprototype.input.DerivedGesture;
import dev.combatprototype.input.DerivedGesture.Hand;
import dev.combatprototype.input.DerivedGesture.Kind;
import dev.combatprototype.input.DerivedInputSequence;
import dev.combatprototype.input.DerivedTap;
import dev.combatprototype.input.DoubleTapWindow;
import dev.combatprototype.network.DerivedInputFeedback;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.network.OwnerPresentationReceipts;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.ultimate.UltimateCooldown;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static dev.combatprototype.network.DerivedSkillInputPayload.*;

@EventBusSubscriber(modid = CombatMod.ID)
public final class DerivedSkillInput {
    private static final long ULTIMATE_MAX_NANOS = 2_000_000_000L;

    /** Server-created authorization handed directly to the selected executor after the hold. */
    public static final class UltimateIntent {
        private final ServerPlayer player;
        private final long token;
        private final Context context;
        private final long requestId;

        private UltimateIntent(ServerPlayer player, long token, Context context) {
            this.player = player;
            this.token = token;
            this.context = context;
            requestId = PerfectCounterattack.nextActionId();
        }

        public ServerPlayer player() { return player; }
        public long token() { return token; }
        public Ability ability() { return context.ability; }
        public Execution parent() { return context.parent; }
        public UUID source() { return parent() == null ? null : context.source; }

        public AbilityRequest request(boolean cooldownReady) {
            return new AbilityRequest(player, player.level().dimension(), requestId, ability(), parent(), cooldownReady);
        }
    }

    private record Context(Ability ability, RatingRank rank, UUID source, Execution parent, long modifier,
                           SpareRecords.Record record) {
        boolean sameRoute(Context current) {
            return current != null && ability == current.ability && source.equals(current.source)
                    && parent == current.parent && modifier == current.modifier;
        }
    }

    private record Candidate(Context context, DerivedTap tap, ItemStack offhand) {
        boolean equipmentMatches(ServerPlayer player) {
            return tap.equipmentMatches(player) && ItemStack.matches(offhand, player.getOffhandItem());
        }

        boolean matches(ServerPlayer player, Context current) {
            return context.sameRoute(current) && equipmentMatches(player);
        }
    }

    /** First-press intent for the legacy charge and phase packets. */
    public static final class AttackPair {
        private final DerivedTap tap;
        private final Candidate candidate;
        private final UUID chargeStop;
        private final boolean rejectedFirstPress;

        private AttackPair(ServerPlayer player, UUID source, long token, long receivedNanos, UUID chargeStop) {
            tap = new DerivedTap(player, source, token, receivedNanos);
            this.chargeStop = chargeStop;
            var context = context(inputs(player), ATTACK, chargeStop);
            candidate = eligible(player, context) ? new Candidate(context, tap, player.getOffhandItem().copy()) : null;
            rejectedFirstPress = context != null && candidate == null;
        }

        public static AttackPair fromTimeStop(ServerPlayer player, UUID source, long token, long receivedNanos) {
            return new AttackPair(player, source, token, receivedNanos, source);
        }

        static AttackPair fromPhase(ServerPlayer player, UUID source, long token, long receivedNanos) {
            return new AttackPair(player, source, token, receivedNanos, null);
        }

        public DerivedTap tap() { return tap; }

        public boolean equipmentMatches(ServerPlayer player) {
            return candidate == null ? tap.equipmentMatches(player) : candidate.equipmentMatches(player);
        }

        public boolean tryPair(long token, long receivedNanos) {
            if (!tap.released() || token <= tap.sequence || !tap.inWindow(receivedNanos)) return false;
            var player = tap.player;
            if (chargeStop != null) {
                if (!TimeStopOrdinaryAttack.canPair(tap)) return false;
                TimeStopOrdinaryAttack.cancel(player, tap.sequence);
            }
            var state = inputs(player);
            String result = execute(state, candidate, context(state, ATTACK, chargeStop), token);
            if (rejectedFirstPress) DerivedInputFeedback.rejected(player, false);
            CombatDiagnostics.log("derived legacy attack player={} source={} firstToken={} token={} intent={} result={}",
                    player.getUUID(), tap.source, tap.sequence, token, candidate == null ? null : candidate.context.ability, result);
            return true;
        }
    }

    private static final class Inputs {
        final ServerPlayer player;
        final Map<Byte, DerivedInputSequence<Candidate>> edges = new HashMap<>();
        long last, modifier, physicalSneak, sneakHeld, pacifySneak;
        long ultimateNoticeToken;

        Inputs(ServerPlayer player) { this.player = player; }
    }

    private static final Map<UUID, Inputs> PLAYERS = new HashMap<>();

    private static Inputs inputs(ServerPlayer player) {
        return PLAYERS.compute(player.getUUID(), (id, old) -> old == null || old.player != player ? new Inputs(player) : old);
    }

    public static void handle(ServerPlayer player, DerivedSkillInputPayload input, long receivedNanos) {
        byte binding = input.binding(), action = input.action();
        long token = input.sequence();
        if (player.isRemoved() || token <= 0 || binding < ATTACK || binding > ULTIMATE_SNEAK
                || action < PRESS || action > COMPLETE || action == COMPLETE && binding != ULTIMATE_SNEAK) return;
        Inputs state = inputs(player);
        if (action != CANCEL && !inputAvailable(player)) {
            clearInputs(state);
            return;
        }
        if (action == PRESS) {
            if (token <= state.last) return;
            if ((binding == SNEAK || binding == ULTIMATE_SNEAK) && state.physicalSneak != 0) return;
            state.last = token;
            if (binding == SNEAK || binding == ULTIMATE_SNEAK) state.physicalSneak = token;
        } else if ((binding == SNEAK || binding == ULTIMATE_SNEAK) && action != COMPLETE && state.physicalSneak == token) {
            state.physicalSneak = 0;
        }
        if (binding == MODIFIER) {
            modifier(state, token, action);
            return;
        }
        if (binding == ULTIMATE_SNEAK) {
            if (action == PRESS && state.modifier == 0 && context(state, SNEAK) != null) state.pacifySneak = token;
            if (state.pacifySneak == token) {
                if (action == COMPLETE) return;
                if (action != PRESS) state.pacifySneak = 0;
                binding = SNEAK;
            }
        }
        if (binding == SNEAK) {
            if (action == PRESS && state.modifier == 0 && state.sneakHeld == 0) state.sneakHeld = token;
            else if (action != PRESS && state.sneakHeld == token) state.sneakHeld = 0;
        }
        boolean fireInput = SusanooManager.isActorActive(player) && (binding == ATTACK || binding == DIRECT_ATTACK && action != PRESS);
        if (fireInput) {
            SusanooManager.fireInput(player, token, action);
        }
        var edges = state.edges.computeIfAbsent(binding, ignored -> new DerivedInputSequence<>());
        if (action == RELEASE) {
            if (edges.release(token, receivedNanos)) {
                if (binding == ULTIMATE_SNEAK) invalidate(state, binding, ignored -> true);
                trace(player, input, null, "released");
            }
            return;
        }
        if (action == CANCEL) {
            if (binding == ULTIMATE_SNEAK) invalidate(state, binding, candidate -> candidate.tap.sequence == token);
            edges.cancel(token);
            return;
        }
        if (fireInput) {
            edges.hold(token, receivedNanos, null);
            return;
        }
        Context current = context(state, binding);
        if (action == COMPLETE) {
            Candidate confirmed = edges.complete(token, receivedNanos, DerivedGesture.ULTIMATE_HOLD_NANOS, ULTIMATE_MAX_NANOS,
                    first -> {
                        state.ultimateNoticeToken = 0;
                        return checkAttempt(player, first, current, true);
                    });
            if (state.ultimateNoticeToken == token) {
                state.ultimateNoticeToken = 0;
                DerivedInputFeedback.rejected(player, true);
            }
            if (confirmed != null) {
                var intent = new UltimateIntent(player, confirmed.tap.sequence, confirmed.context);
                boolean started = switch (intent.ability()) {
                    case BODYSLAM -> BodyslamManager.executeConfirmed(intent);
                    case DIMENSION_CUT -> DimensionCutManager.executeConfirmed(intent);
                    default -> false;
                };
                if (started) clearCompetingActions(state);
                else DerivedInputFeedback.rejected(player, true);
                trace(player, input, confirmed.context, started ? "executed" : "executor_rejected");
                publishExecution(player, intent.ability(), started);
            } else {
                trace(player, input, null, "confirmation_rejected");
            }
            return;
        }
        if (binding != ULTIMATE_SNEAK) invalidate(state, ULTIMATE_SNEAK, ignored -> true);
        boolean deliberateAttempt = state.modifier != 0
                && (binding == DIRECT_ATTACK || binding == DIRECT_BACK || binding == ULTIMATE_SNEAK);
        var eligibility = eligibility(player, current);
        long cooldownObservedTick = eligibility.cooldownTicks() > 0 ? ParryManager.clock(player) : -1;
        var candidate = eligibility.allowed() ? new Candidate(current,
                new DerivedTap(player, current.source, token, receivedNanos), player.getOffhandItem().copy()) : null;
        if (binding == ULTIMATE_SNEAK || binding == DIRECT_ATTACK) {
            if (edges.hold(token, receivedNanos, candidate)) {
                if (binding == DIRECT_ATTACK) execute(state, input, candidate, binding);
                else {
                    state.ultimateNoticeToken = token;
                    trace(player, input, current, "confirming");
                }
            } else {
                if ((current != null || deliberateAttempt) && (candidate == null || binding == ULTIMATE_SNEAK)) {
                    DerivedInputFeedback.rejected(player, binding == ULTIMATE_SNEAK,
                            current == null ? null : current.ability, eligibility.cooldownTicks());
                    publishCooldown(player, current, eligibility, cooldownObservedTick);
                }
                trace(player, input, current, "press_rejected");
            }
            return;
        }
        long window = binding == BACK || binding == DIRECT_BACK
                ? CombatConfig.DERIVED_BACK_DOUBLE_TAP_TICKS.get() * DerivedGesture.TICK_NANOS : DoubleTapWindow.DERIVED_NANOS;
        Candidate first = edges.tap(token, receivedNanos, window, candidate,
                pending -> checkAttempt(player, pending, current, false));
        if (first != null) execute(state, input, first, binding);
        else {
            if (candidate == null && (current != null && current.ability != null || deliberateAttempt)) {
                DerivedInputFeedback.rejected(player, false, current == null ? null : current.ability, eligibility.cooldownTicks());
                publishCooldown(player, current, eligibility, cooldownObservedTick);
            }
            trace(player, input, current, "unconfirmed");
        }
    }

    private static void modifier(Inputs state, long token, byte action) {
        if (action == PRESS && state.modifier == 0) {
            state.modifier = token;
            state.sneakHeld = 0;
            discard(state, SNEAK);
            discard(state, BACK);
            discard(state, ATTACK);
            PhaseDashManager.clearPending(state.player);
            TimeStopSwordTap.cancel(state.player);
            TimeStopGrabManager.cancelPending(state.player);
            invalidate(state, ULTIMATE_SNEAK, candidate -> candidate.context.modifier == 0);
        } else if (action != PRESS && token == state.modifier) {
            state.modifier = 0;
            discard(state, DIRECT_BACK);
            invalidate(state, ULTIMATE_SNEAK, candidate -> candidate.context.modifier == token);
        }
    }

    private static Context context(Inputs state, byte binding) {
        return context(state, binding, null);
    }

    private static Context context(Inputs state, byte binding, UUID chargeStop) {
        var player = state.player;
        if (!inputAvailable(player) || !ChargeControl.validPosture(player) || CombatStatus.hasActionSession(player)
                || AttackWindup.committed(player) || DerivedActions.preparing(player)) return null;
        var stop = TimeStopManager.sourceId(player);
        if (binding == ATTACK && !Objects.equals(stop, chargeStop)) return null;
        var item = player.getMainHandItem();
        Hand hand = item.isEmpty() ? Hand.EMPTY
                : WeaponClassifier.classify(item) == ChargeKind.SWORD ? Hand.SWORD : Hand.OTHER;
        if (binding == SNEAK) {
            if (TimeStopManager.hasEmergencySession(player) || state.modifier != 0 || ChargeManager.isCharging(player)
                    || stop != null && hand != Hand.OTHER) return null;
            var record = SpareRecords.aimed(player);
            return record == null ? null : new Context(null, null, record.id(), null, 0, record);
        }
        if (hand == Hand.OTHER || CombatStatus.isOrdinaryPhased(player)) return null;
        boolean modified = state.modifier != 0;
        Kind kind = switch (binding) {
            case ATTACK, DIRECT_ATTACK -> Kind.ATTACK;
            case BACK, DIRECT_BACK -> Kind.BACK;
            case ULTIMATE_SNEAK -> Kind.ULTIMATE;
            default -> null;
        };
        if (kind == null || kind != Kind.ULTIMATE && modified != (binding == DIRECT_ATTACK || binding == DIRECT_BACK)) return null;
        var phase = EvasiveEffects.snapshot(player);
        UUID source = stop != null ? stop : phase != null && phase.outcome() == ParryOutcome.PHASE ? phase.source() : null;
        if (source == null && (!modified || CombatStatus.blocksActions(player)) || kind == Kind.ULTIMATE && source != null && stop == null)
            return null;
        Execution parent = source == null ? null : stop != null ? TimeStopManager.execution(player, source)
                : EvasiveEffects.phaseExecution(player, source);
        RatingRank rank;
        if (parent != null) rank = parent.transaction().lockedEffectiveRank();
        else if (source == null) rank = ServerRating.snapshot(player).effectiveRank();
        else if (!modified && kind != Kind.ULTIMATE && !BuiltinDefenseEffects.isLivePlayer(player) && !EvasiveEffects.isPerfectPhased(player))
            rank = stop != null ? RatingRank.S : RatingRank.A;
        else return null;
        Ability ability = DerivedGesture.select(rank, hand, kind);
        return ability == null ? null : new Context(ability, rank, source != null ? source : player.getUUID(), parent, state.modifier, null);
    }

    private record Eligibility(boolean allowed, long cooldownTicks) {
        static final Eligibility ALLOWED = new Eligibility(true, 0);
        static final Eligibility UNAVAILABLE = new Eligibility(false, 0);

        static Eligibility fromCooldown(long ticks) {
            return ticks == 0 ? ALLOWED : new Eligibility(false, ticks);
        }
    }

    private static boolean eligible(ServerPlayer player, Context context) {
        return eligibility(player, context).allowed();
    }

    private static Eligibility eligibility(ServerPlayer player, Context context) {
        if (context == null) return Eligibility.UNAVAILABLE;
        if (context.record != null) return Eligibility.ALLOWED;
        var ready = switch (context.ability) {
            case VOID_DOMAIN -> Eligibility.fromCooldown(DomainSkills.voidCooldown(player));
            case GARDEN_DOMAIN -> Eligibility.fromCooldown(DomainSkills.gardenCooldown(player));
            case BODYSLAM, DIMENSION_CUT -> ultimateEligibility(player, context.parent);
            default -> Eligibility.ALLOWED;
        };
        if (!ready.allowed()) return ready;
        return (context.parent == null && !context.source.equals(player.getUUID())
                || AbilityTransactions.canConfirm(player, context.ability, context.parent))
                ? Eligibility.ALLOWED : Eligibility.UNAVAILABLE;
    }

    private static Eligibility ultimateEligibility(ServerPlayer player, Execution parent) {
        var rating = ServerRating.snapshot(player);
        boolean qualified = rating.effectiveRank() == RatingRank.SSS
                && (rating.emergencyGeneration() == 0 || parent != null && parent.ability() == Ability.TIME_STOP)
                && !rating.expiryPending() && (rating.sssDeadline() < 0 || rating.tick() < rating.sssDeadline());
        return qualified ? Eligibility.fromCooldown(UltimateCooldown.remainingShared(player)) : Eligibility.UNAVAILABLE;
    }

    private static boolean checkAttempt(ServerPlayer player, Candidate candidate, Context current, boolean confirmation) {
        if (!candidate.matches(player, current)) {
            DerivedInputFeedback.rejected(player, confirmation);
            return false;
        }
        var eligibility = eligibility(player, candidate.context);
        if (!eligibility.allowed()) {
            DerivedInputFeedback.rejected(player, confirmation, candidate.context.ability, eligibility.cooldownTicks());
        }
        return eligibility.allowed();
    }

    private static void execute(Inputs state, DerivedSkillInputPayload input, Candidate candidate, byte binding) {
        String result = execute(state, candidate, context(state, binding), input.sequence());
        trace(state.player, input, candidate.context, result);
        var ability = candidate.context.ability;
        if (ability != null && !result.equals("intent_invalidated")) publishExecution(state.player, ability, result.equals("executed"));
    }

    private static void publishExecution(ServerPlayer player, Ability ability, boolean started) {
        var action = OwnerPresentationReceipts.derivedAction(ability);
        if (started) OwnerPresentationReceipts.accepted(player, action);
        else OwnerPresentationReceipts.rejected(player, action, "unknown");
    }

    private static void publishCooldown(ServerPlayer player, Context context, Eligibility eligibility, long observedTick) {
        long remaining = eligibility.cooldownTicks();
        if (context == null || context.ability == null || remaining <= 0) return;
        long deadline = remaining < Integer.MAX_VALUE ? observedTick + remaining : -1;
        OwnerPresentationReceipts.rejected(player, OwnerPresentationReceipts.derivedAction(context.ability), "cooldown", deadline);
    }

    private static String execute(Inputs state, Candidate candidate, Context current, long token) {
        var player = state.player;
        if (candidate == null || !checkAttempt(player, candidate, current, false)) {
            return "intent_invalidated";
        }
        var first = candidate.context;
        boolean started;
        if (first.source.equals(player.getUUID())) {
            started = switch (first.ability) {
                case PHASE_JAB -> PhaseDashManager.startDirect(player);
                case SMALL_SUSANOO, LARGE_SUSANOO -> SusanooManager.startDirect(player, first.ability == Ability.LARGE_SUSANOO, token);
                case VOID_DOMAIN -> DomainSkills.beginVoidDirect(player);
                case SMALL_SWORD_DANCE, LARGE_SWORD_DANCE -> FinisherManager.startDirect(player, first.ability == Ability.LARGE_SWORD_DANCE, token);
                case TRIPLE_GRAB -> TimeStopGrabManager.startDirect(player, token);
                case GARDEN_DOMAIN -> DomainSkills.beginGardenDirect(player);
                default -> false;
            };
        } else if (DerivedActions.reserve(player)) {
            try {
                started = first.record != null ? Pacification.apply(player, first.record) : switch (first.ability) {
                    case PHASE_JAB -> PhaseDashManager.startFromPhase(player, candidate.tap);
                    case SMALL_SUSANOO, LARGE_SUSANOO -> SusanooManager.start(player, first.source, first.ability == Ability.LARGE_SUSANOO, token);
                    case VOID_DOMAIN -> DomainSkills.beginVoid(player, first.source);
                    case SMALL_SWORD_DANCE, LARGE_SWORD_DANCE -> FinisherManager.startFromState(player, first.source,
                            first.ability == Ability.LARGE_SWORD_DANCE, token, candidate.tap);
                    case TRIPLE_GRAB -> TimeStopGrabManager.startFromTimeStop(player, token, candidate.tap);
                    case GARDEN_DOMAIN -> DomainSkills.beginGarden(player, first.source);
                    default -> false;
                };
            } finally {
                DerivedActions.release(player);
            }
        } else started = false;
        if (started) clearCompetingActions(state);
        else DerivedInputFeedback.rejected(player, false);
        return started ? "executed" : "executor_rejected";
    }

    private static void clearCompetingActions(Inputs state) {
        state.edges.values().forEach(DerivedInputSequence::discard);
        state.ultimateNoticeToken = 0;
        AttackWindup.cancelForDerived(state.player);
        ChargeManager.cancel(state.player);
    }

    private static void invalidate(Inputs state, byte binding, Predicate<Candidate> invalid) {
        var edges = state.edges.get(binding);
        if (edges != null && edges.invalidate(invalid) && binding == ULTIMATE_SNEAK) {
            state.ultimateNoticeToken = 0;
            DerivedInputFeedback.rejected(state.player, true);
        }
    }

    private static void discard(Inputs state, byte binding) {
        var edges = state.edges.get(binding);
        if (edges != null) edges.discard();
    }

    public static void checkEquipment(ServerPlayer player) {
        var state = PLAYERS.get(player.getUUID());
        if (state != null && state.player == player) {
            for (byte binding : state.edges.keySet()) invalidate(state, binding, pending -> !pending.equipmentMatches(player));
        }
    }

    public static boolean sneakHeld(ServerPlayer player) {
        if (!inputAvailable(player)) return false;
        if (player.connection == null || player.connection.getConnection().channel() == null
                || !player.connection.hasChannel(TYPE)) return player.isShiftKeyDown();
        var state = PLAYERS.get(player.getUUID());
        return state != null && state.player == player && state.modifier == 0 && state.sneakHeld != 0;
    }

    private static boolean inputAvailable(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && player.containerMenu == player.inventoryMenu
                && !StunManager.isStunned(player) && !EntityFreezeManager.isFrozen(player);
    }

    private static void clearInputs(Inputs state) {
        invalidate(state, ULTIMATE_SNEAK, ignored -> true);
        state.edges.clear();
        state.ultimateNoticeToken = 0;
        state.modifier = state.physicalSneak = state.sneakHeld = state.pacifySneak = 0;
    }

    static void emergencyBoundary(ServerPlayer player) {
        var state = PLAYERS.get(player.getUUID());
        if (state != null && state.player == player) clearInputs(state);
        PhaseDashManager.clearPending(player);
    }

    private static void trace(ServerPlayer player, DerivedSkillInputPayload input, Context context, String result) {
        CombatDiagnostics.log("derived input player={} token={} binding={} edge={} intent={} result={}", player.getUUID(),
                input.sequence(), input.binding(), input.action(), context == null ? null : context.ability, result);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        for (var state : PLAYERS.values()) {
            if (!inputAvailable(state.player)) {
                clearInputs(state);
                continue;
            }
            for (byte binding : state.edges.keySet()) {
                if (binding == DIRECT_ATTACK) continue;
                var current = context(state, binding);
                invalidate(state, binding, pending -> !pending.matches(state.player, current) || !eligible(state.player, pending.context));
            }
        }
    }

    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        var state = PLAYERS.get(event.getEntity().getUUID());
        if (state != null && state.player == event.getEntity()) clearInputs(state);
    }

    @SubscribeEvent public static void clone(PlayerEvent.Clone event) {
        var player = event.getOriginal();
        var state = PLAYERS.get(player.getUUID());
        if (state != null && state.player == player) PLAYERS.remove(player.getUUID(), state);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { PLAYERS.remove(event.getEntity().getUUID()); }

    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { PLAYERS.clear(); }

    private DerivedSkillInput() {}
}
