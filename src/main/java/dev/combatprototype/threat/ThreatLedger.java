package dev.combatprototype.threat;

import dev.combatprototype.threat.ThreatEvent.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import static dev.combatprototype.threat.ThreatEvent.UNKNOWN_TICK;

/** One server-thread ledger per session. A phase can reach an authoritative decision once. */
public final class ThreatLedger {
    private static final long CANDIDATE_TICKS = 200;
    private static final long OPEN_COMMITMENT_TICKS = 1200;
    private static final long RETAIN_TICKS = 40;
    private static final long EXTREME_WINDOW_TICKS = 3;

    private final Map<Key, ThreatEvent> phases = new LinkedHashMap<>();
    private final Map<UUID, Long> lastConsumption = new HashMap<>();
    private final Set<String> disabledAdapters = new HashSet<>();
    private final Map<String, Object> adapterAuthorities = new HashMap<>();
    private final Consumer<ThreatEvent> publish;
    private long lastAttackId;
    private long lastAdvancedTick = UNKNOWN_TICK;

    static final class SweepSeries {
        private final ThreatEvent launch;
        private final Object authority;
        private Key key;
        private long tick;
        private boolean mayContinue;

        Key key() { return key; }

        private SweepSeries(ThreatEvent launch, Object authority) {
            this.launch = launch;
            this.authority = authority;
            key = launch.key();
            tick = launch.decisionTick();
        }
    }

    public ThreatLedger() {
        this(event -> {});
    }

    public ThreatLedger(Consumer<ThreatEvent> publish) {
        this.publish = Objects.requireNonNull(publish);
    }

    /** Starts a new attack generation, or returns null for a disabled source or stale tick. */
    @Nullable
    public Key candidate(Source source, @Nullable UUID target, long observedTick) {
        if (observedTick < 0) throw new IllegalArgumentException("negative server tick");
        if (observedTick < lastAdvancedTick || !isAdapterEnabled(source.adapter())) return null;
        return addCandidate(nextAttack(), source, target, observedTick);
    }

    private Key nextAttack() {
        Key key = new Key(Math.incrementExact(lastAttackId), 0);
        lastAttackId = key.attackId();
        return key;
    }

    /** Providers call this only for a new independent dodge opportunity in an already identified attack. */
    @Nullable
    public Key nextPhase(Key prior, @Nullable UUID target, long observedTick) {
        ThreatEvent previous = phases.get(prior);
        if (previous == null || previous.stage() != Stage.RESOLVED || observedTick <= previous.decisionTick()
                || observedTick < lastAdvancedTick) return null;
        Key key = new Key(prior.attackId(), Math.incrementExact(prior.phaseId()));
        if (phases.containsKey(key) || !isAdapterEnabled(previous.source().adapter())) return null;
        return addCandidate(key, previous.source(), target, observedTick);
    }

    private Key addCandidate(Key key, Source source, @Nullable UUID target, long observedTick) {
        return addCandidate(key, source, target, observedTick, observedTick);
    }

    private Key addCandidate(Key key, Source source, @Nullable UUID target, long observedTick, long updatedTick) {
        put(new ThreatEvent(key, source, target, Relationship.UNKNOWN, Stage.CANDIDATE, observedTick,
                UNKNOWN_TICK, UNKNOWN_TICK, updatedTick, null, null, Map.of(), Set.of()));
        return key;
    }

    @Nullable
    SweepSeries beginSweeps(Source source, long now, Sweep geometry) {
        Key key = candidate(source, null, now);
        if (key == null || !commit(key, now, now, geometry)) return null;
        ThreatEvent launch = phases.get(key);
        return launch == null || launch.stage() != Stage.COMMITTED ? null
                : new SweepSeries(launch, authority(source.adapter()));
    }

    boolean nextSweep(SweepSeries series, long now) {
        ThreatEvent launch = series.launch;
        String adapter = launch.source().adapter();
        if (!series.mayContinue || now <= series.tick || now < lastAdvancedTick
                || now - launch.commitmentTick() >= OPEN_COMMITMENT_TICKS
                || !ownsAuthority(adapter, series.authority)) return false;
        Key key = new Key(series.key.attackId(), Math.incrementExact(series.key.phaseId()));
        if (phases.containsKey(key)) return false;
        series.mayContinue = false;
        series.key = key;
        series.tick = now;
        addCandidate(key, launch.source(), null, launch.observedTick(), now);
        ThreatEvent candidate = phases.get(key);
        if (candidate == null || candidate.stage() != Stage.CANDIDATE) return false;
        put(new ThreatEvent(key, launch.source(), null, Relationship.UNKNOWN, Stage.COMMITTED,
                launch.observedTick(), launch.commitmentTick(), now, now, launch.committedGeometry(),
                null, Map.of(), Set.of()));
        return true;
    }

    boolean resolveSweep(SweepSeries series, long now, Sweep geometry, boolean empty, Observation... observations) {
        if (!resolve(series.key, now, geometry, observations)) return false;
        series.mayContinue = empty && observations.length == 0;
        return true;
    }

    void cancelSweeps(SweepSeries series, long now) {
        series.mayContinue = false;
        ThreatEvent phase = phases.get(series.key);
        if (phase != null && (phase.stage() == Stage.CANDIDATE || phase.stage() == Stage.COMMITTED))
            expire(series.key, now);
    }

    /** A real commitment with no known future impact tick, such as a flying arrow. */
    public boolean commit(Key key, long commitTick, Geometry geometry) {
        return commit(key, commitTick, UNKNOWN_TICK, geometry, Relationship.UNKNOWN);
    }

    public boolean commit(Key key, long commitTick, long decisionTick, Geometry geometry) {
        return commit(key, commitTick, decisionTick, geometry, Relationship.UNKNOWN);
    }

    /** Scheduled decisions remain sealed. If the source fails to execute then, expire this phase. */
    public boolean commit(Key key, long commitTick, long decisionTick, Geometry geometry,
                          Relationship targetRelationship) {
        ThreatEvent candidate = phases.get(key);
        if (candidate == null || candidate.stage() != Stage.CANDIDATE || commitTick < candidate.observedTick()
                || commitTick < lastAdvancedTick
                || commitTick - candidate.observedTick() >= CANDIDATE_TICKS
                || (decisionTick != UNKNOWN_TICK && decisionTick < commitTick)) return false;
        Objects.requireNonNull(geometry);
        Objects.requireNonNull(targetRelationship);
        if (candidate.target() == null && targetRelationship != Relationship.UNKNOWN) return false;
        put(new ThreatEvent(key, candidate.source(), candidate.target(), targetRelationship, Stage.COMMITTED,
                candidate.observedTick(), commitTick, decisionTick, commitTick, geometry, null, Map.of(), Set.of()));
        return true;
    }

    /** With observation disabled at entry, reserve an identity for native control without publishing a phase. */
    @Nullable
    Key scheduleRedEye(Source source, @Nullable Key interrupted, long now, long decision, Geometry geometry) {
        if (now < 0 || now < lastAdvancedTick || decision <= now) return null;
        Objects.requireNonNull(geometry);
        Key key = interrupted == null ? nextAttack()
                : new Key(interrupted.attackId(), Math.incrementExact(interrupted.phaseId()));
        if (phases.containsKey(key)) return null;
        if (!isAdapterEnabled(source.adapter())) return key;

        addCandidate(key, source, null, now);
        if (!commit(key, now, decision, geometry)) {
            expire(key, Math.max(now, lastAdvancedTick));
            return null;
        }
        // Lifecycle listeners can revoke the phase during publication.
        var committed = phases.get(key);
        return committed != null && committed.stage() == Stage.COMMITTED ? key : null;
    }

    /** Records all applicable players in one native decision, including explicitly rejected outcomes. */
    public boolean resolve(Key key, long decisionTick, Geometry actualGeometry, Observation... observations) {
        ThreatEvent committed = phases.get(key);
        if (committed == null || committed.stage() != Stage.COMMITTED || decisionTick < committed.commitmentTick()
                || decisionTick < lastAdvancedTick) return false;
        if (committed.decisionTick() == UNKNOWN_TICK) {
            if (decisionTick - committed.commitmentTick() >= OPEN_COMMITMENT_TICKS) return false;
        } else if (decisionTick != committed.decisionTick()) {
            return false;
        }
        Objects.requireNonNull(actualGeometry);
        Map<UUID, Observation> byPlayer = new LinkedHashMap<>();
        for (Observation observation : observations) {
            if (committed.target() != null && !committed.target().equals(observation.player())) return false;
            if (byPlayer.putIfAbsent(observation.player(), observation) != null) return false;
        }
        put(new ThreatEvent(key, committed.source(), committed.target(), committed.targetRelationship(), Stage.RESOLVED,
                committed.observedTick(), committed.commitmentTick(), decisionTick, decisionTick,
                committed.committedGeometry(), actualGeometry, byPlayer, committed.consumedPlayers()));
        return true;
    }

    public boolean expire(Key key, long nowTick) {
        ThreatEvent phase = phases.get(key);
        if (phase == null || phase.stage() == Stage.EXPIRED || nowTick < phase.updatedTick()) return false;
        put(new ThreatEvent(key, phase.source(), phase.target(), phase.targetRelationship(), Stage.EXPIRED,
                phase.observedTick(), phase.commitmentTick(), phase.decisionTick(), nowTick,
                phase.committedGeometry(), phase.actualGeometry(), phase.observations(), phase.consumedPlayers()));
        return true;
    }

    public Optional<ThreatEvent> event(Key key) {
        return Optional.ofNullable(phases.get(key));
    }

    public List<ThreatEvent> events() {
        return List.copyOf(phases.values());
    }

    /** Targeted hostile commitments are intent only. Check current danger and obstruction before use. */
    public List<ThreatEvent> commitmentsFor(UUID player, ResourceKey<Level> dimension, long nowTick) {
        return phases.values().stream().filter(phase -> phase.stage() == Stage.COMMITTED
                && player.equals(phase.target()) && phase.targetRelationship() == Relationship.HOSTILE
                && dimension.equals(phase.source().dimension())
                && phase.commitmentTick() <= nowTick && phase.decisionTick() >= nowTick).toList();
    }

    public boolean credibleFor(UUID player, ResourceKey<Level> dimension, long nowTick) {
        return phases.values().stream().anyMatch(phase -> {
            if (!dimension.equals(phase.source().dimension()) || phase.source().attacker() == null
                    || phase.targetRelationship() == Relationship.NON_HOSTILE) return false;
            if (phase.stage() == Stage.COMMITTED) {
                return player.equals(phase.target()) && phase.targetRelationship() == Relationship.HOSTILE
                        && phase.committedGeometry() != null && phase.commitmentTick() <= nowTick
                        && (phase.decisionTick() == UNKNOWN_TICK ? nowTick - phase.commitmentTick() < OPEN_COMMITMENT_TICKS
                                : nowTick <= phase.decisionTick());
            }
            if (phase.stage() != Stage.RESOLVED || nowTick != phase.decisionTick() || phase.actualGeometry() == null)
                return false;
            var observation = phase.observations().get(player);
            return observation != null && observation.relationship() == Relationship.HOSTILE
                    && observation.evidence() == Evidence.AUTHORITATIVE
                    && (observation.outcome() == Outcome.HIT && observation.obstruction() == Obstruction.CLEAR
                    || observation.outcome() == Outcome.BLOCKED && observation.obstruction() == Obstruction.SHIELD);
        });
    }

    /** Read this tick's verified proof for the current player and dimension without claiming it. */
    public Optional<Avoidance> previewBest(UUID player, ResourceKey<Level> dimension, long decisionTick) {
        return best(eligible(player, dimension, decisionTick));
    }

    /**
     * Call once after all providers for the tick have finished. All eligible phases for the player are consumed
     * together and one strongest proof is returned. Independent later phases may qualify on their own tick.
     */
    public Optional<Avoidance> consumeBest(UUID player, ResourceKey<Level> dimension, long decisionTick) {
        return best(consumeAvoidances(player, dimension, decisionTick, proof -> true));
    }

    public List<Avoidance> consumeAvoidances(UUID player, ResourceKey<Level> dimension, long decisionTick,
                                            Predicate<Avoidance> eligible) {
        List<Avoidance> accepted = eligible(player, dimension, decisionTick).stream().filter(eligible).toList();
        if (accepted.isEmpty()) return accepted;
        lastConsumption.put(player, decisionTick);
        for (Avoidance proof : accepted) {
            ThreatEvent phase = phases.get(proof.key());
            Set<UUID> consumed = new HashSet<>(phase.consumedPlayers());
            consumed.add(player);
            phases.put(phase.key(), new ThreatEvent(phase.key(), phase.source(), phase.target(),
                    phase.targetRelationship(), phase.stage(), phase.observedTick(), phase.commitmentTick(),
                    phase.decisionTick(), phase.updatedTick(), phase.committedGeometry(), phase.actualGeometry(),
                    phase.observations(), consumed));
        }
        return accepted;
    }

    private List<Avoidance> eligible(UUID player, ResourceKey<Level> dimension, long decisionTick) {
        if (decisionTick < lastAdvancedTick || decisionTick <= lastConsumption.getOrDefault(player, UNKNOWN_TICK))
            return List.of();
        List<Avoidance> matches = new ArrayList<>();
        for (ThreatEvent phase : phases.values()) {
            if (phase.stage() != Stage.RESOLVED || phase.decisionTick() != decisionTick
                    || !dimension.equals(phase.source().dimension())
                    || phase.consumedPlayers().contains(player)) continue;
            Observation observation = phase.observations().get(player);
            if (observation == null) continue;
            long actionTick = verifiedActionTick(phase, observation);
            if (actionTick == UNKNOWN_TICK) continue;
            Precision precision = decisionTick - actionTick <= EXTREME_WINDOW_TICKS ? Precision.EXTREME : Precision.NORMAL;
            matches.add(new Avoidance(phase.key(), player, decisionTick, actionTick, observation.outcome(), precision));
        }
        return matches;
    }

    private static Optional<Avoidance> best(List<Avoidance> proofs) {
        for (Avoidance proof : proofs) {
            if (proof.precision() == Precision.EXTREME) return Optional.of(proof);
        }
        return proofs.isEmpty() ? Optional.empty() : Optional.of(proofs.getFirst());
    }

    private static long verifiedActionTick(ThreatEvent phase, Observation observation) {
        Movement movement = observation.movement();
        Geometry geometry = phase.actualGeometry();
        if (movement == null || geometry == null || phase.source().attacker() == null
                || phase.targetRelationship() == Relationship.NON_HOSTILE
                || observation.relationship() != Relationship.HOSTILE || observation.obstruction() != Obstruction.CLEAR
                || movement.tick() < phase.commitmentTick() || movement.tick() > phase.decisionTick()) return UNKNOWN_TICK;

        if (observation.outcome() == Outcome.B_STEP_IMMUNE && observation.evidence() == Evidence.PRE_IMMUNITY_COLLISION
                && observation.bStepStartedTick() >= 0 && observation.bStepStartedTick() <= phase.decisionTick()
                && geometry.intersects(movement.after())) return observation.bStepStartedTick();

        if (observation.outcome() == Outcome.GEOMETRIC_AVOIDANCE && observation.evidence() == Evidence.GEOMETRIC_COUNTERFACTUAL
                && geometry.intersects(movement.before()) && !geometry.intersects(movement.after())) return movement.tick();

        return UNKNOWN_TICK;
    }

    public boolean isAdapterEnabled(String adapter) {
        return !disabledAdapters.contains(adapter);
    }

    Object authority(String adapter) {
        return adapterAuthorities.computeIfAbsent(adapter, ignored -> new Object());
    }

    boolean ownsAuthority(String adapter, @Nullable Object authority) {
        return authority != null && isAdapterEnabled(adapter) && adapterAuthorities.get(adapter) == authority;
    }

    /** Revoking a provider expires and removes its phases together with their consumption sets. */
    public void setAdapterEnabled(String adapter, boolean enabled, long nowTick) {
        if (enabled) {
            disabledAdapters.remove(adapter);
            return;
        }
        if (!disabledAdapters.add(adapter)) return;
        adapterAuthorities.remove(adapter);
        for (ThreatEvent phase : events()) {
            if (!phase.source().adapter().equals(adapter)) continue;
            expire(phase.key(), nowTick);
            phases.remove(phase.key());
        }
    }

    /** Advances expiry after native decisions for this tick. No entry survives indefinitely without evidence. */
    public void advance(long nowTick) {
        if (nowTick < lastAdvancedTick) return;
        lastAdvancedTick = nowTick;
        for (ThreatEvent phase : events()) {
            boolean expired = switch (phase.stage()) {
                case CANDIDATE -> nowTick - phase.observedTick() >= CANDIDATE_TICKS;
                case COMMITTED -> phase.decisionTick() != UNKNOWN_TICK
                        ? nowTick > phase.decisionTick() : nowTick - phase.commitmentTick() >= OPEN_COMMITMENT_TICKS;
                case RESOLVED -> nowTick - phase.decisionTick() >= RETAIN_TICKS;
                case EXPIRED -> false;
            };
            if (expired) expire(phase.key(), nowTick);
        }
        phases.values().removeIf(phase -> phase.stage() == Stage.EXPIRED && nowTick - phase.updatedTick() >= RETAIN_TICKS);
        lastConsumption.values().removeIf(tick -> nowTick - tick >= RETAIN_TICKS);
    }

    private void put(ThreatEvent event) {
        phases.put(event.key(), event);
        publish.accept(event);
    }
}
