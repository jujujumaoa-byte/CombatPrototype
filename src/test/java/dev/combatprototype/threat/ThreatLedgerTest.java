package dev.combatprototype.threat;

import dev.combatprototype.threat.ThreatEvent.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static dev.combatprototype.threat.ThreatEvent.UNKNOWN_TICK;
import static org.junit.jupiter.api.Assertions.*;

class ThreatLedgerTest {
    private static final UUID ATTACKER = new UUID(0, 1);
    private static final UUID DIRECT = new UUID(0, 2);
    private static final UUID PLAYER = new UUID(0, 3);
    private static final UUID OTHER_PLAYER = new UUID(0, 4);
    private static final Source MELEE_SOURCE = new Source("test_melee", ATTACKER, ATTACKER, Level.OVERWORLD);
    private static final Source ARROW_SOURCE = new Source("test_arrow", ATTACKER, DIRECT, Level.OVERWORLD);
    private static final Source OWNERLESS_ARROW = new Source("test_arrow", null, DIRECT, Level.OVERWORLD);
    private static final AABB IN = new AABB(1, 0, -0.3, 1.6, 1.8, 0.3);
    private static final AABB OUT = IN.move(0, 0, 2);
    private static final AABB ALWAYS_OUT = OUT.move(0, 0, 1.5);
    private static final Geometry REACH = new Reach(new AABB(-1, 0, -1, 2, 2, 1));
    private static final Sweep SWEEP = new Sweep(new Vec3(0, 1, 0), new Vec3(3, 1, 0), (double) 0.3F);
    private static final long COMMIT = 12;
    private static final long DECISION = 20;

    @ParameterizedTest(name = "{0}")
    @MethodSource("labeledSamples")
    void classifiesLabeledSamples(String label, Source source, Geometry geometry, Observation observation, Precision expected) {
        ThreatLedger ledger = new ThreatLedger();
        Key key = ledger.candidate(source, PLAYER, COMMIT);
        assertTrue(ledger.commit(key, COMMIT, DECISION, geometry));
        assertTrue(ledger.resolve(key, DECISION, geometry, observation));
        assertEquals(expected, ledger.previewBest(PLAYER, Level.OVERWORLD, DECISION).map(Avoidance::precision).orElse(null), label);
    }

    /** Hand-labeled synthetic counterfactuals. These measure rule execution, not natural combat incidence. */
    private static Stream<Arguments> labeledSamples() {
        Movement lastThree = new Movement(17, IN, OUT);
        Movement impact = new Movement(DECISION, IN, IN);
        return Stream.of(
                Arguments.of("melee leaves at three ticks", MELEE_SOURCE, REACH, geometric(lastThree), Precision.EXTREME),
                Arguments.of("melee leaves at four ticks", MELEE_SOURCE, REACH, geometric(new Movement(16, IN, OUT)), Precision.NORMAL),
                Arguments.of("melee active exit before same-tick decision", MELEE_SOURCE, REACH,
                        geometric(new Movement(20, IN, OUT)), Precision.EXTREME),
                Arguments.of("arrow line crosses prior box but misses current box", ARROW_SOURCE, SWEEP, geometric(lastThree), Precision.EXTREME),
                Arguments.of("B starts three ticks before pre-filter melee collision", MELEE_SOURCE, REACH, bStep(impact, 17), Precision.EXTREME),
                Arguments.of("B starts four ticks before pre-filter melee collision", MELEE_SOURCE, REACH, bStep(impact, 16), Precision.NORMAL),
                Arguments.of("B starts on tick of pre-filter arrow collision", ARROW_SOURCE, SWEEP, bStep(impact, 20), Precision.EXTREME),
                Arguments.of("wall obstructs hypothetical arrow", ARROW_SOURCE, SWEEP, observed(Relationship.HOSTILE, Obstruction.BLOCK,
                        Outcome.GEOMETRIC_AVOIDANCE, Evidence.GEOMETRIC_COUNTERFACTUAL, lastThree, UNKNOWN_TICK), null),
                Arguments.of("shield intercepts otherwise dangerous melee", MELEE_SOURCE, REACH, observed(Relationship.HOSTILE, Obstruction.SHIELD,
                        Outcome.GEOMETRIC_AVOIDANCE, Evidence.GEOMETRIC_COUNTERFACTUAL, lastThree, UNKNOWN_TICK), null),
                Arguments.of("another entity intercepts arrow", ARROW_SOURCE, SWEEP, observed(Relationship.HOSTILE, Obstruction.OTHER_ENTITY,
                        Outcome.GEOMETRIC_AVOIDANCE, Evidence.GEOMETRIC_COUNTERFACTUAL, lastThree, UNKNOWN_TICK), null),
                Arguments.of("obstruction remains unknown", MELEE_SOURCE, REACH, observed(Relationship.HOSTILE, Obstruction.UNKNOWN,
                        Outcome.GEOMETRIC_AVOIDANCE, Evidence.GEOMETRIC_COUNTERFACTUAL, lastThree, UNKNOWN_TICK), null),
                Arguments.of("arrow misses both boxes", ARROW_SOURCE, SWEEP, geometric(new Movement(17, OUT, ALWAYS_OUT)), null),
                Arguments.of("melee misses both boxes", MELEE_SOURCE, REACH, geometric(new Movement(17, OUT, ALWAYS_OUT)), null),
                Arguments.of("active movement keeps player in danger", MELEE_SOURCE, REACH, geometric(new Movement(17, IN, IN.move(0, 0, 0.1))), null),
                Arguments.of("near-miss heuristic lacks authoritative confirmation", ARROW_SOURCE, SWEEP, observed(Relationship.HOSTILE, Obstruction.CLEAR,
                        Outcome.GEOMETRIC_AVOIDANCE, Evidence.UNCONFIRMED, lastThree, UNKNOWN_TICK), null),
                Arguments.of("free higher-tier immunity is not a dodge", MELEE_SOURCE, REACH, observed(Relationship.HOSTILE, Obstruction.CLEAR,
                        Outcome.HIGHER_IMMUNITY, Evidence.PRE_IMMUNITY_COLLISION, impact, 17), null),
                Arguments.of("B proof obtained after immunity filter", MELEE_SOURCE, REACH, observed(Relationship.HOSTILE, Obstruction.CLEAR,
                        Outcome.B_STEP_IMMUNE, Evidence.AUTHORITATIVE, impact, 17), null),
                Arguments.of("B has no real collision", ARROW_SOURCE, SWEEP, bStep(new Movement(20, OUT, ALWAYS_OUT), 17), null),
                Arguments.of("B input timestamp after decision", MELEE_SOURCE, REACH, bStep(impact, 21), null),
                Arguments.of("friendly fire geometry looks threatening", MELEE_SOURCE, REACH, observed(Relationship.NON_HOSTILE, Obstruction.CLEAR,
                        Outcome.GEOMETRIC_AVOIDANCE, Evidence.GEOMETRIC_COUNTERFACTUAL, lastThree, UNKNOWN_TICK), null),
                Arguments.of("unverified hostility", ARROW_SOURCE, SWEEP, observed(Relationship.UNKNOWN, Obstruction.CLEAR,
                        Outcome.GEOMETRIC_AVOIDANCE, Evidence.GEOMETRIC_COUNTERFACTUAL, lastThree, UNKNOWN_TICK), null),
                Arguments.of("ownerless arrow has no hostile source", OWNERLESS_ARROW, SWEEP, geometric(lastThree), null),
                Arguments.of("movement before attack commitment", MELEE_SOURCE, REACH, geometric(new Movement(11, IN, OUT)), null),
                Arguments.of("actual native hit despite displacement", MELEE_SOURCE, REACH, observed(Relationship.HOSTILE, Obstruction.CLEAR,
                        Outcome.HIT, Evidence.AUTHORITATIVE, lastThree, UNKNOWN_TICK), null),
                Arguments.of("pre-existing protection bars hurt", MELEE_SOURCE, REACH, observed(Relationship.HOSTILE, Obstruction.CLEAR,
                        Outcome.PROTECTED, Evidence.AUTHORITATIVE, lastThree, UNKNOWN_TICK), null)
        );
    }

    @Test
    void publishesImmutableStageChainWithStableKeyAndSnapshots() {
        List<ThreatEvent> published = new ArrayList<>();
        ThreatLedger ledger = new ThreatLedger(published::add);
        Key phase = ledger.candidate(MELEE_SOURCE, PLAYER, 10);
        assertTrue(ledger.commit(phase, 12, 20, REACH, Relationship.HOSTILE));
        assertTrue(ledger.resolve(phase, 20, REACH, geometric(new Movement(17, IN, OUT))));
        assertEquals(phase, ledger.consumeBest(PLAYER, Level.OVERWORLD, 20).orElseThrow().key());
        assertTrue(ledger.expire(phase, 21));
        assertEquals(List.of(Stage.CANDIDATE, Stage.COMMITTED, Stage.RESOLVED, Stage.EXPIRED),
                published.stream().map(ThreatEvent::stage).toList());
        assertTrue(published.stream().allMatch(event -> event.key().equals(phase)));
        assertEquals(10, published.getLast().observedTick());
        assertEquals(12, published.getLast().commitmentTick());
        assertEquals(20, published.getLast().decisionTick());
        assertTrue(published.get(2).consumedPlayers().isEmpty());
        assertEquals(Set.of(PLAYER), published.getLast().consumedPlayers());
    }

    @Test
    void keepsScheduledDecisionSealedWhenThePlannedNativeTickIsMissed() {
        ThreatLedger ledger = new ThreatLedger();
        Key phase = ledger.candidate(MELEE_SOURCE, PLAYER, 10);
        assertFalse(ledger.resolve(phase, 10, REACH));
        assertTrue(ledger.commit(phase, 12, 20, REACH));
        assertFalse(ledger.commit(phase, 13, 21, REACH));
        assertFalse(ledger.resolve(phase, 19, REACH));
        ledger.advance(20);
        assertEquals(Stage.COMMITTED, ledger.event(phase).orElseThrow().stage());
        ledger.advance(21);
        assertEquals(Stage.EXPIRED, ledger.event(phase).orElseThrow().stage());
        assertFalse(ledger.resolve(phase, 20, REACH));
        assertFalse(ledger.resolve(phase, 21, REACH));
    }

    @Test
    void untargetedFlightCannotActAsAConfirmedThreatForAnyPlayer() {
        ThreatLedger ledger = new ThreatLedger();
        Key flight = ledger.candidate(ARROW_SOURCE, null, 2);
        assertTrue(ledger.commit(flight, 3, SWEEP));
        assertEquals(UNKNOWN_TICK, ledger.event(flight).orElseThrow().decisionTick());
        assertTrue(ledger.commitmentsFor(PLAYER, Level.OVERWORLD, 10).isEmpty());
        assertTrue(ledger.previewBest(PLAYER, Level.OVERWORLD, 10).isEmpty());
        assertFalse(ledger.credibleFor(PLAYER, Level.OVERWORLD, 10));

        Key melee = ledger.candidate(MELEE_SOURCE, PLAYER, 10);
        assertTrue(ledger.commit(melee, 12, 20, REACH, Relationship.HOSTILE));
        assertEquals(List.of(melee), ledger.commitmentsFor(PLAYER, Level.OVERWORLD, 12).stream().map(ThreatEvent::key).toList());
        assertTrue(ledger.commitmentsFor(PLAYER, Level.NETHER, 12).isEmpty());
        assertTrue(ledger.resolve(flight, 20, SWEEP, geometric(new Movement(17, IN, OUT))));
        assertEquals(20, ledger.event(flight).orElseThrow().decisionTick());
        assertFalse(ledger.resolve(flight, 20, SWEEP));
    }

    @Test
    void credibleTimeRequiresTargetedCommitmentOrAnAuthoritativeImpact() {
        ThreatLedger ledger = new ThreatLedger();
        Key phase = ledger.candidate(MELEE_SOURCE, PLAYER, COMMIT);
        assertFalse(ledger.credibleFor(PLAYER, Level.OVERWORLD, COMMIT));
        assertTrue(ledger.commit(phase, COMMIT, DECISION, REACH, Relationship.HOSTILE));
        assertTrue(ledger.credibleFor(PLAYER, Level.OVERWORLD, COMMIT));
        assertFalse(ledger.credibleFor(PLAYER, Level.NETHER, COMMIT));
        assertFalse(ledger.credibleFor(OTHER_PLAYER, Level.OVERWORLD, COMMIT));
        assertTrue(ledger.resolve(phase, DECISION, REACH, observed(Relationship.HOSTILE, Obstruction.BLOCK,
                Outcome.BLOCKED, Evidence.AUTHORITATIVE, null, UNKNOWN_TICK)));
        assertFalse(ledger.credibleFor(PLAYER, Level.OVERWORLD, DECISION));
        assertTrue(ledger.consumeBest(PLAYER, Level.OVERWORLD, DECISION).isEmpty());

        Key impact = ledger.candidate(ARROW_SOURCE, null, DECISION);
        assertTrue(ledger.commit(impact, DECISION, DECISION, SWEEP));
        assertTrue(ledger.resolve(impact, DECISION, SWEEP, observed(Relationship.HOSTILE, Obstruction.CLEAR,
                Outcome.HIT, Evidence.AUTHORITATIVE, null, UNKNOWN_TICK)));
        assertTrue(ledger.credibleFor(PLAYER, Level.OVERWORLD, DECISION));
        assertFalse(ledger.credibleFor(PLAYER, Level.OVERWORLD, DECISION + 1));
        assertTrue(ledger.consumeBest(PLAYER, Level.OVERWORLD, DECISION).isEmpty());
    }

    @Test
    void emptySweepClosesAndLaterSweepKeepsTheFlightCommitmentAfterHistoryExpires() {
        List<ThreatEvent> published = new ArrayList<>();
        ThreatLedger ledger = new ThreatLedger(published::add);
        var series = ledger.beginSweeps(ARROW_SOURCE, 10, SWEEP);
        assertNotNull(series);
        assertFalse(ledger.resolveSweep(series, 11, SWEEP, true));
        assertTrue(ledger.resolveSweep(series, 10, SWEEP, true));
        ThreatEvent miss = published.getLast();
        assertEquals(Stage.RESOLVED, miss.stage());
        assertEquals(10, miss.decisionTick());
        assertTrue(miss.observations().isEmpty());
        assertTrue(ledger.previewBest(PLAYER, Level.OVERWORLD, 10).isEmpty());
        assertFalse(ledger.nextSweep(series, 10));

        ledger.advance(50);
        ledger.advance(90);
        assertTrue(ledger.event(miss.key()).isEmpty());
        assertTrue(ledger.nextSweep(series, 100));
        assertTrue(ledger.resolveSweep(series, 100, SWEEP, false, geometric(new Movement(98, IN, OUT))));
        ThreatEvent decision = published.getLast();
        assertEquals(new Key(miss.key().attackId(), miss.key().phaseId() + 1), decision.key());
        assertEquals(10, decision.commitmentTick());
        assertEquals(100, decision.decisionTick());
        assertEquals(decision.key(), ledger.consumeBest(PLAYER, Level.OVERWORLD, 100).orElseThrow().key());
        assertFalse(ledger.nextSweep(series, 101));
    }

    @Test
    void disablingAndReenablingAnAdapterDoesNotResumeAnOldSweepSeries() {
        ThreatLedger ledger = new ThreatLedger();
        var oldSeries = ledger.beginSweeps(ARROW_SOURCE, 10, SWEEP);
        assertTrue(ledger.resolveSweep(oldSeries, 10, SWEEP, true));
        ledger.setAdapterEnabled(ARROW_SOURCE.adapter(), false, 11);
        ledger.setAdapterEnabled(ARROW_SOURCE.adapter(), true, 12);
        assertNotNull(ledger.beginSweeps(ARROW_SOURCE, 12, SWEEP));
        assertFalse(ledger.nextSweep(oldSeries, 13));
    }

    @Test
    void sameTickConsumesAllEligiblePhasesButReturnsOnlyTheStrongest() {
        ThreatLedger ledger = new ThreatLedger();
        Key normal = ledger.candidate(MELEE_SOURCE, PLAYER, COMMIT);
        assertTrue(ledger.commit(normal, COMMIT, DECISION, REACH));
        assertTrue(ledger.resolve(normal, DECISION, REACH, geometric(new Movement(16, IN, OUT))));
        Key extreme = ledger.candidate(ARROW_SOURCE, null, COMMIT);
        assertTrue(ledger.commit(extreme, COMMIT, SWEEP));
        assertTrue(ledger.resolve(extreme, DECISION, SWEEP, geometric(new Movement(17, IN, OUT)),
                new Observation(OTHER_PLAYER, Relationship.HOSTILE, Obstruction.CLEAR, Outcome.GEOMETRIC_AVOIDANCE,
                        Evidence.GEOMETRIC_COUNTERFACTUAL, new Movement(17, IN, OUT), UNKNOWN_TICK)));

        assertEquals(extreme, ledger.previewBest(PLAYER, Level.OVERWORLD, DECISION).orElseThrow().key());
        assertEquals(extreme, ledger.consumeBest(PLAYER, Level.OVERWORLD, DECISION).orElseThrow().key());
        assertTrue(ledger.consumeBest(PLAYER, Level.OVERWORLD, DECISION).isEmpty());
        assertEquals(Set.of(PLAYER), ledger.event(normal).orElseThrow().consumedPlayers());
        assertEquals(extreme, ledger.consumeBest(OTHER_PLAYER, Level.OVERWORLD, DECISION).orElseThrow().key());
        assertEquals(Set.of(PLAYER, OTHER_PLAYER), ledger.event(extreme).orElseThrow().consumedPlayers());
    }

    @Test
    void repeatedContactsStayInOnePhaseUntilADeclaredIndependentOpportunity() {
        ThreatLedger ledger = new ThreatLedger();
        Key first = ledger.candidate(MELEE_SOURCE, PLAYER, COMMIT);
        assertNull(ledger.nextPhase(first, PLAYER, 13));
        assertTrue(ledger.commit(first, COMMIT, DECISION, REACH));
        assertTrue(ledger.resolve(first, DECISION, REACH, geometric(new Movement(17, IN, OUT))));
        assertTrue(ledger.consumeBest(PLAYER, Level.OVERWORLD, DECISION).isPresent());
        assertFalse(ledger.resolve(first, 21, REACH, geometric(new Movement(20, IN, OUT))));
        assertNull(ledger.nextPhase(first, PLAYER, DECISION));
        Key next = ledger.nextPhase(first, PLAYER, 23);
        assertEquals(first.attackId(), next.attackId());
        assertEquals(first.phaseId() + 1, next.phaseId());
        assertNull(ledger.nextPhase(first, PLAYER, 23));
        assertTrue(ledger.commit(next, 23, 26, REACH));
        assertTrue(ledger.resolve(next, 26, REACH, geometric(new Movement(25, IN, OUT))));
        assertEquals(next, ledger.consumeBest(PLAYER, Level.OVERWORLD, 26).orElseThrow().key());
    }

    @Test
    void disablingOneProviderDiscardsItsStateWithoutReusingItsId() {
        ThreatLedger ledger = new ThreatLedger();
        Key arrow = ledger.candidate(ARROW_SOURCE, null, 10);
        Key melee = ledger.candidate(MELEE_SOURCE, PLAYER, 10);
        ledger.setAdapterEnabled(ARROW_SOURCE.adapter(), false, 12);
        assertFalse(ledger.isAdapterEnabled(ARROW_SOURCE.adapter()));
        assertTrue(ledger.event(arrow).isEmpty());
        assertEquals(Stage.CANDIDATE, ledger.event(melee).orElseThrow().stage());
        assertNull(ledger.candidate(ARROW_SOURCE, PLAYER, 13));
        ledger.setAdapterEnabled(ARROW_SOURCE.adapter(), true, 13);
        assertTrue(ledger.candidate(ARROW_SOURCE, PLAYER, 13).attackId() > arrow.attackId());
    }

    @Test
    void prunesStaleCandidatesAndFlightsAndRejectsPastSettlement() {
        ThreatLedger ledger = new ThreatLedger();
        Key candidate = ledger.candidate(MELEE_SOURCE, PLAYER, 10);
        Key flight = ledger.candidate(ARROW_SOURCE, null, 12);
        Key recent = ledger.candidate(MELEE_SOURCE, PLAYER, 12);
        assertTrue(ledger.commit(flight, 12, SWEEP));
        assertTrue(ledger.commit(recent, 12, 20, REACH));
        assertTrue(ledger.resolve(recent, 20, REACH, geometric(new Movement(17, IN, OUT))));
        ledger.advance(21);
        assertTrue(ledger.consumeBest(PLAYER, Level.OVERWORLD, 20).isEmpty());
        assertNull(ledger.candidate(MELEE_SOURCE, PLAYER, 20));
        ledger.advance(210);
        assertEquals(Stage.EXPIRED, ledger.event(candidate).orElseThrow().stage());
        assertEquals(Stage.COMMITTED, ledger.event(flight).orElseThrow().stage());
        ledger.advance(250);
        assertTrue(ledger.event(candidate).isEmpty());
        ledger.advance(1212);
        assertEquals(Stage.EXPIRED, ledger.event(flight).orElseThrow().stage());
        ledger.advance(1252);
        assertTrue(ledger.events().isEmpty());
    }

    @Test
    void claimRemainsScopedToCurrentDimensionAndStillPaysAtMostOnce() {
        ThreatLedger ledger = new ThreatLedger();
        Source elsewhere = new Source("test_melee", ATTACKER, DIRECT, Level.NETHER);
        Key local = ledger.candidate(MELEE_SOURCE, PLAYER, COMMIT);
        Key remote = ledger.candidate(elsewhere, PLAYER, COMMIT);
        assertTrue(ledger.commit(local, COMMIT, DECISION, REACH));
        assertTrue(ledger.commit(remote, COMMIT, DECISION, REACH));
        assertTrue(ledger.resolve(local, DECISION, REACH, geometric(new Movement(16, IN, OUT))));
        assertTrue(ledger.resolve(remote, DECISION, REACH, geometric(new Movement(17, IN, OUT))));
        assertEquals(local, ledger.consumeBest(PLAYER, Level.OVERWORLD, DECISION).orElseThrow().key());
        assertTrue(ledger.consumeBest(PLAYER, Level.NETHER, DECISION).isEmpty());
    }

    @Test
    void rejectsObservationsForWrongPlayerAndDuplicateNativeResults() {
        ThreatLedger ledger = new ThreatLedger();
        Key targeted = ledger.candidate(MELEE_SOURCE, OTHER_PLAYER, COMMIT);
        Observation escape = geometric(new Movement(17, IN, OUT));
        assertTrue(ledger.commit(targeted, COMMIT, DECISION, REACH));
        assertFalse(ledger.resolve(targeted, DECISION, REACH, escape));
        Key flight = ledger.candidate(ARROW_SOURCE, null, COMMIT);
        assertTrue(ledger.commit(flight, COMMIT, SWEEP));
        assertFalse(ledger.resolve(flight, DECISION, SWEEP, escape, escape));
        assertTrue(ledger.resolve(flight, DECISION, SWEEP, escape));
    }

    private static Observation geometric(Movement movement) {
        return observed(Relationship.HOSTILE, Obstruction.CLEAR, Outcome.GEOMETRIC_AVOIDANCE,
                Evidence.GEOMETRIC_COUNTERFACTUAL, movement, UNKNOWN_TICK);
    }

    private static Observation bStep(Movement impact, long startedTick) {
        return observed(Relationship.HOSTILE, Obstruction.CLEAR, Outcome.B_STEP_IMMUNE,
                Evidence.PRE_IMMUNITY_COLLISION, impact, startedTick);
    }

    private static Observation observed(Relationship relationship, Obstruction obstruction, Outcome outcome,
                                        Evidence evidence, Movement movement, long bStepStartedTick) {
        return new Observation(PLAYER, relationship, obstruction, outcome, evidence, movement, bStepStartedTick);
    }
}
