package dev.combatprototype.visuals.presentation;

import static dev.combatprototype.visuals.presentation.CombatPresentationClient.*;
import static dev.combatprototype.visuals.presentation.CombatPresentationClock.UNSET;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;

/** The receive state, independent of the optional wire classes and of render backends. */
final class CombatPresentationState {
    private static final long RECEIPT_MAX_AGE_TICKS = 8;
    private static final long SUBJECT_RETENTION_TICKS = 64;

    final CombatPresentationClock clock = new CombatPresentationClock();
    final Map<Integer, Tracked> subjects = new HashMap<>();
    final Queue<Receipt<Availability>> availability = new ArrayDeque<>();
    final Queue<Receipt<Feedback>> feedback = new ArrayDeque<>();
    final Queue<Receipt<Score>> scores = new ArrayDeque<>();
    private final Set<UUID> retiredSessions = new HashSet<>();
    private UUID session;
    private boolean bound;
    private long eventSequence = UNSET;
    private long levelEventFloor = UNSET;
    private boolean awaitingRecoveryPulse;
    private long recoveryTick = UNSET;

    boolean session(UUID incoming) {
        if (incoming.equals(session)) {
            bound = true;
            return true;
        }
        if (bound || retiredSessions.contains(incoming)) return false;
        if (session != null) retiredSessions.add(session);
        session = incoming;
        bound = true;
        eventSequence = levelEventFloor = UNSET;
        clock.reset(false);
        return true;
    }

    void changeLevel(boolean sameConnection) {
        subjects.clear();
        clearReceipts();
        bound = false;
        awaitingRecoveryPulse = false;
        recoveryTick = UNSET;
        if (!sameConnection) {
            session = null;
            retiredSessions.clear();
            eventSequence = UNSET;
        }
        levelEventFloor = sameConnection ? Math.max(eventSequence, clock.pulseSequence()) : UNSET;
        clock.reset(sameConnection);
    }

    void pulse(long sequence, long tick, long now) {
        if (clock.pulse(sequence, tick, now) && awaitingRecoveryPulse
                && tick > recoveryTick && tick >= clock.verifiedTick()) {
            recoveryTick = tick;
            awaitingRecoveryPulse = false;
        }
    }

    void advance(long now) {
        if (clock.expire(now)) {
            awaitingRecoveryPulse = true;
            recoveryTick = clock.verifiedTick();
            invalidateLayers();
        }
    }

    CombatPresentationClock.Sample sample(long now) {
        return awaitingRecoveryPulse
                ? new CombatPresentationClock.Sample(CombatPresentationClock.Status.UNKNOWN, OptionalLong.empty(), 0)
                : clock.sample(now);
    }

    Tracked subject(Subject subject, long sequence) {
        if (sequence <= levelEventFloor) return null;
        eventSequence = Math.max(eventSequence, sequence);
        Tracked tracked = subjects.get(subject.entityId());
        if (tracked == null || subject.generation() > tracked.subject.generation()) {
            tracked = new Tracked(subject);
            subjects.put(subject.entityId(), tracked);
        }
        return tracked.subject.equals(subject) && sequence > tracked.retiredSequence ? tracked : null;
    }

    void phase(Tracked tracked, Channel channel, Phase phase, long sequence, long tick, long now) {
        if (phase.instanceId() < 0 || phase.active() && (phase.startTick() < 0
                || phase.startTick() >= phase.endTickExclusive())) return;
        Window window = tracked.windows.computeIfAbsent(new Stream(channel, phase.kind()), ignored -> new Window());
        if (sequence <= window.sequence || phase.instanceId() < window.instance) return;
        if (phase.active() && phase.instanceId() == window.instance && window.cancelled) return;
        if (channel == Channel.ACTION && phase.kind().startsWith("ux03_")
                && !tracked.selectRepresentative(phase, sequence)) return;
        tracked.note(sequence, tick);
        clock.verify(tick, now);
        window.sequence = sequence;
        window.instance = phase.instanceId();
        window.cancelled = !phase.active();
        if (!phase.equals(window.phase)) {
            window.phase = phase;
            window.lease = null;
        }
    }

    void retire(Tracked tracked, long sequence, long tick, long now) {
        if (sequence <= tracked.lastSequence) return;
        tracked.note(sequence, tick);
        clock.verify(tick, now);
        tracked.retiredSequence = sequence;
        tracked.clearPhases();
        discardReceipts(tracked.subject);
    }

    void localRemoval(Tracked tracked) {
        tracked.removed = true;
        tracked.removedAt = clock.verifiedTick();
        tracked.clearPhases();
        discardReceipts(tracked.subject);
    }

    void availability(Tracked tracked, Availability result, long sequence, long tick, long now) {
        if (sequence <= tracked.availabilitySequence) return;
        tracked.note(sequence, tick);
        tracked.availabilitySequence = sequence;
        receive(availability, tracked, result, tick, now);
    }

    void feedback(Tracked tracked, Feedback result, long sequence, long tick, long now) {
        if (sequence <= tracked.feedbackSequence) return;
        tracked.feedbackSequence = sequence;
        tracked.feedbackSeen.values().removeIf(seenTick -> !timely(seenTick));
        FeedbackKey key = new FeedbackKey(result.instanceId(), result.phaseId(), result.targetEntityId(), result.result());
        if (tracked.feedbackSeen.putIfAbsent(key, tick) != null) return;
        tracked.note(sequence, tick);
        receive(feedback, tracked, result, tick, now);
    }

    void score(Tracked tracked, Score result, long sequence, long tick, long now) {
        if (result.scoreSequence() <= tracked.scoreSequence) return;
        tracked.note(sequence, tick);
        tracked.scoreSequence = result.scoreSequence();
        receive(scores, tracked, result, tick, now);
    }

    private <T> void receive(Queue<Receipt<T>> queue, Tracked tracked, T event, long tick, long now) {
        clock.verify(tick, now);
        if (!awaitingRecoveryPulse && tick > recoveryTick && timely(tick)) {
            queue.add(new Receipt<>(tracked.subject, tick, event));
        }
    }

    private boolean timely(long tick) {
        return clock.verifiedTick() - tick <= RECEIPT_MAX_AGE_TICKS;
    }

    <T> List<Receipt<T>> drain(Queue<Receipt<T>> queue, long now, Predicate<Subject> visible) {
        return drain(queue, now, visible, ignored -> true);
    }

    <T> List<Receipt<T>> drain(Queue<Receipt<T>> queue, long now, Predicate<Subject> visible, Predicate<T> accepts) {
        boolean verified = sample(now).status() == CombatPresentationClock.Status.VERIFIED;
        List<Receipt<T>> selected = new ArrayList<>();
        queue.removeIf(receipt -> {
            if (!accepts.test(receipt.event())) return false;
            selected.add(receipt);
            return true;
        });
        // Resolving an entity can locally retire it and discard other receipts from the original queue.
        selected.removeIf(receipt -> {
            Tracked tracked = subjects.get(receipt.subject().entityId());
            return !verified || !timely(receipt.serverTick()) || tracked == null || !tracked.subject.equals(receipt.subject())
                    || tracked.removed || !visible.test(receipt.subject());
        });
        return List.copyOf(selected);
    }

    void invalidateLayers() {
        clearReceipts();
        subjects.values().forEach(tracked -> tracked.windows.values().forEach(window -> window.lease = null));
    }

    void prune(long now) {
        var sample = sample(now);
        if (sample.status() == CombatPresentationClock.Status.UNKNOWN) return;
        availability.removeIf(receipt -> !timely(receipt.serverTick()));
        feedback.removeIf(receipt -> !timely(receipt.serverTick()));
        scores.removeIf(receipt -> !timely(receipt.serverTick()));
        long cutoff = sample.verifiedTick().orElseThrow() - SUBJECT_RETENTION_TICKS;
        for (var iterator = subjects.values().iterator(); iterator.hasNext();) {
            Tracked tracked = iterator.next();
            if (tracked.entity != null && !tracked.removed && tracked.retiredSequence < tracked.lastSequence) continue;
            if (Math.max(tracked.lastTick, tracked.removedAt) >= cutoff) continue;
            levelEventFloor = Math.max(levelEventFloor, tracked.lastSequence);
            iterator.remove();
        }
    }

    private void clearReceipts() {
        availability.clear();
        feedback.clear();
        scores.clear();
    }

    private void discardReceipts(Subject subject) {
        availability.removeIf(receipt -> receipt.subject().equals(subject));
        feedback.removeIf(receipt -> receipt.subject().equals(subject));
        scores.removeIf(receipt -> receipt.subject().equals(subject));
    }

    Frame frame(Tracked tracked, Channel channel, String kind, long now) {
        var sample = sample(now);
        if (tracked == null || tracked.removed || sample.status() == CombatPresentationClock.Status.UNKNOWN) {
            return Frame.unknown();
        }
        Window window = tracked.windows.get(new Stream(channel, kind));
        if (window == null || window.phase == null) return Frame.unknown();
        Phase phase = window.phase;
        long tick = sample.verifiedTick().orElseThrow();
        if (window.cancelled || tick >= phase.endTickExclusive()
                || channel == Channel.ACTION && RepresentativeAction.find(kind) != null
                && !kind.equals(tracked.representative)) {
            window.lease = null;
            return new Frame(Status.INACTIVE, phase, tick, null);
        }
        if (tick < phase.startTick()) return new Frame(Status.PENDING, phase, tick, null);
        if (window.lease == null) window.lease = new Lease(tracked.subject, channel, kind);
        return new Frame(Status.ACTIVE, phase, tick, window.lease);
    }

    Frame representativeFrame(Tracked tracked, long now) {
        if (tracked == null || tracked.representative == null) return Frame.unknown();
        return frame(tracked, Channel.ACTION, tracked.representative, now);
    }

    static final class Tracked {
        final Subject subject;
        private final Map<Stream, Window> windows = new HashMap<>();
        private final Map<FeedbackKey, Long> feedbackSeen = new HashMap<>();
        private final Map<RepresentativeAction.Group, RepresentativeGroup> representativeGroups = new HashMap<>();
        private String representative;
        private long representativeSequence = UNSET;
        Entity entity;
        boolean removed;
        long removedAt = UNSET;
        private long retiredSequence = UNSET;
        private long lastSequence = UNSET;
        private long lastTick = UNSET;
        private long availabilitySequence = UNSET;
        private long feedbackSequence = UNSET;
        private long scoreSequence = UNSET;

        Tracked(Subject subject) {
            this.subject = subject;
        }

        private void note(long sequence, long tick) {
            lastSequence = Math.max(lastSequence, sequence);
            lastTick = Math.max(lastTick, tick);
        }

        private void clearPhases() {
            windows.values().forEach(Window::clear);
            representativeGroups.clear();
            representative = null;
            representativeSequence = UNSET;
        }

        private boolean selectRepresentative(Phase phase, long sequence) {
            var action = RepresentativeAction.find(phase.kind());
            if (action == null || sequence <= representativeSequence) return false;
            int phaseOrder = action.phaseOrder(phase.phase());
            if (phaseOrder < 0) return false;
            var group = action.group();
            RepresentativeGroup state = representativeGroups.computeIfAbsent(group, ignored -> new RepresentativeGroup());
            if (phase.instanceId() < state.instance) return false;
            if (phase.instanceId() > state.instance) {
                state.instance = phase.instanceId();
                state.action = action;
                state.redirected = state.cancelled = false;
            } else if (state.cancelled) return false;
            else if (action != state.action) {
                if (!phase.active() || !action.canRedirect() || !state.action.canRedirect() || state.redirected
                        || phaseOrder != 0 || !state.phase.equals("windup") || phase.startTick() < state.start) return false;
                state.action = action;
                state.redirected = true;
            } else if (phaseOrder < action.phaseOrder(state.phase) || phase.active() && (phase.startTick() < state.start
                    || phaseOrder == action.phaseOrder(state.phase)
                    && (phase.startTick() != state.start || !phase.phase().equals(state.phase)))) return false;
            state.phase = phase.phase();
            state.start = phase.startTick();
            state.cancelled = !phase.active();
            representativeSequence = sequence;
            var previous = representative == null ? null : RepresentativeAction.find(representative);
            if (phase.active()) {
                if (previous != null && group != previous.group()) {
                    representativeGroups.get(previous.group()).cancelled = true;
                }
                representative = phase.kind();
            }
            else if (previous != null && group == previous.group()) representative = null;
            return true;
        }
    }

    private static final class RepresentativeGroup {
        long instance = UNSET, start;
        RepresentativeAction action;
        String phase;
        boolean redirected, cancelled;
    }

    private static final class Window {
        private long sequence = UNSET;
        private long instance = UNSET;
        private boolean cancelled;
        private Phase phase;
        private Lease lease;

        private void clear() {
            phase = null;
            lease = null;
        }
    }

    private record Stream(Channel channel, String kind) {}
    private record FeedbackKey(long instanceId, long phaseId, int targetId, String result) {}
}
