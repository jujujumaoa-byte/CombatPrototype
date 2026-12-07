package dev.combatprototype.threat;

import dev.combatprototype.threat.PersistentThreats.Area;
import dev.combatprototype.threat.PersistentThreats.Blast;
import dev.combatprototype.threat.PersistentThreats.Ray;
import dev.combatprototype.threat.ThreatEvent.*;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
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

class PersistentThreatsTest {
    private static final UUID ATTACKER = new UUID(0, 1);
    private static final UUID PLAYER = new UUID(0, 2);
    private static final UUID OTHER_PLAYER = new UUID(0, 3);
    private static final Source SOURCE = new Source("persistent/test", ATTACKER, ATTACKER, Level.OVERWORLD);
    private static final AABB IN = new AABB(1, 0, -0.3, 1.6, 1.8, 0.3);
    private static final AABB OUT = IN.move(0, 0, 3);
    private static final Ray RAY = new Ray(new Vec3(0, 1, 0), new Vec3(3, 1, 0));
    private static final Area AREA = new Area(new AABB(-2, 0, -2, 2, 2, 2));
    private static final Blast BLAST = new Blast(Vec3.ZERO, 2);

    private final AtomicLong clock = new AtomicLong(10);
    private final ThreatLedger ledger = new ThreatLedger();
    private final PersistentThreats attack = new PersistentThreats(ledger, SOURCE, clock::get);

    @Test
    void sustainedRayDecidesOnceAndEachPlayerCanConsumeOnce() {
        Key phase = attack.openTell(0, 16, 23, RAY);
        assertNotNull(phase);
        assertNull(attack.openTell(0, 16, 23, RAY));
        ThreatEvent commitment = ledger.event(phase).orElseThrow();
        assertEquals(10, commitment.observedTick());
        assertEquals(10, commitment.commitmentTick());
        assertEquals(16, commitment.decisionTick());

        Observation first = exit(PLAYER, 14, IN, OUT);
        Observation second = exit(OTHER_PLAYER, 15, IN, OUT);
        clock.set(15);
        assertFalse(attack.resolveDecision(phase, RAY, first, second));
        clock.set(16);
        assertFalse(attack.resolveDecision(phase, RAY, first, first));
        assertTrue(attack.resolveDecision(phase, new Ray(RAY.from(), RAY.to()), first, second));
        assertFalse(attack.resolveDecision(phase, RAY, first));
        assertTrue(ledger.consumeBest(PLAYER, Level.NETHER, 16).isEmpty());
        assertEquals(phase, ledger.consumeBest(PLAYER, Level.OVERWORLD, 16).orElseThrow().key());
        assertEquals(phase, ledger.consumeBest(OTHER_PLAYER, Level.OVERWORLD, 16).orElseThrow().key());
        assertTrue(ledger.consumeBest(PLAYER, Level.OVERWORLD, 16).isEmpty());
        assertTrue(ledger.consumeBest(OTHER_PLAYER, Level.OVERWORLD, 16).isEmpty());
        assertEquals(Set.of(PLAYER, OTHER_PLAYER), ledger.event(phase).orElseThrow().consumedPlayers());

        for (long tick = 17; tick <= 23; tick++) {
            clock.set(tick);
            ledger.advance(tick);
            assertFalse(attack.resolveDecision(phase, RAY, first));
            assertNull(attack.openTell(1, tick + 1, tick + 1, RAY));
            assertTrue(ledger.consumeBest(PLAYER, Level.OVERWORLD, tick).isEmpty());
        }
        assertEquals(1, ledger.events().size());
    }

    @Test
    void renewedTellGetsItsOwnCommitmentAndDecisionUnderTheSameAttack() {
        Key first = attack.openTell(2, 14, 19, RAY);
        clock.set(14);
        assertTrue(attack.resolveDecision(first, RAY, exit(PLAYER, 13, IN, OUT)));
        assertEquals(first, ledger.consumeBest(PLAYER, Level.OVERWORLD, 14).orElseThrow().key());

        clock.set(20);
        assertNull(attack.openTell(2, 24, 26, AREA));
        assertNull(attack.openTell(1, 24, 26, AREA));
        Key second = attack.openTell(3, 24, 26, AREA);
        assertEquals(new Key(first.attackId(), first.phaseId() + 1), second);
        assertNull(attack.openTell(3, 24, 26, AREA));
        assertEquals(20, ledger.event(second).orElseThrow().commitmentTick());

        clock.set(24);
        Observation current = exit(PLAYER, 21, IN, OUT);
        assertFalse(attack.resolveDecision(first, RAY, current));
        assertTrue(attack.resolveDecision(second, AREA, current, exit(OTHER_PLAYER, 19, IN, OUT)));
        Avoidance proof = ledger.consumeBest(PLAYER, Level.OVERWORLD, 24).orElseThrow();
        assertEquals(second, proof.key());
        assertEquals(Precision.EXTREME, proof.precision());
        assertTrue(ledger.consumeBest(OTHER_PLAYER, Level.OVERWORLD, 24).isEmpty());
    }

    @Test
    void missingOrChangedNativeDecisionCannotBeRecoveredByLaterContact() {
        assertNull(attack.openTell(0, 10, 12, RAY));
        assertNull(attack.openTell(0, 14, 13, RAY));
        assertTrue(ledger.events().isEmpty());
        Key phase = attack.openTell(0, 14, 18, RAY);
        Observation observation = exit(PLAYER, 13, IN, OUT);
        clock.set(14);
        assertFalse(attack.resolveDecision(phase, AREA, observation));
        assertEquals(Stage.COMMITTED, ledger.event(phase).orElseThrow().stage());
        assertTrue(ledger.consumeBest(PLAYER, Level.OVERWORLD, 14).isEmpty());

        clock.set(15);
        assertFalse(attack.resolveDecision(phase, RAY, observation));
        ledger.advance(15);
        assertEquals(Stage.EXPIRED, ledger.event(phase).orElseThrow().stage());
        clock.set(19);
        assertNull(attack.openTell(1, 21, 22, RAY));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ineligibleObservations")
    void nativeDecisionCannotClaimWithoutVerifiedAvoidance(String label, Observation observation) {
        Key phase = attack.openTell(0, 16, 19, RAY);
        clock.set(16);
        assertTrue(attack.resolveDecision(phase, RAY, observation));
        assertTrue(ledger.consumeBest(PLAYER, Level.OVERWORLD, 16).isEmpty(), label);
    }

    private static Stream<Arguments> ineligibleObservations() {
        Movement movement = new Movement(14, IN, OUT);
        return Stream.of(
                Arguments.of("wall covers the prior box", geometric(Obstruction.BLOCK, Relationship.HOSTILE, movement)),
                Arguments.of("shield covers the prior box", geometric(Obstruction.SHIELD, Relationship.HOSTILE, movement)),
                Arguments.of("another entity intercepts", geometric(Obstruction.OTHER_ENTITY, Relationship.HOSTILE, movement)),
                Arguments.of("uncertain exposure", geometric(Obstruction.UNKNOWN, Relationship.HOSTILE, movement)),
                Arguments.of("friendly source", geometric(Obstruction.CLEAR, Relationship.NON_HOSTILE, movement)),
                Arguments.of("unknown relationship", geometric(Obstruction.CLEAR, Relationship.UNKNOWN, movement)),
                Arguments.of("ray misses both boxes", exit(PLAYER, 14, OUT, OUT.move(1, 0, 0))),
                Arguments.of("player stays in ray", exit(PLAYER, 14, IN, IN.move(0.1, 0, 0))),
                Arguments.of("move happens before the tell", exit(PLAYER, 9, IN, OUT)),
                Arguments.of("move happens after the decision", exit(PLAYER, 17, IN, OUT)),
                Arguments.of("actual native hit", outcome(Outcome.HIT, Evidence.AUTHORITATIVE, movement, UNKNOWN_TICK)),
                Arguments.of("unconfirmed near miss", outcome(Outcome.GEOMETRIC_AVOIDANCE, Evidence.UNCONFIRMED,
                        movement, UNKNOWN_TICK)),
                Arguments.of("higher immunity", outcome(Outcome.HIGHER_IMMUNITY, Evidence.PRE_IMMUNITY_COLLISION,
                        new Movement(16, IN, IN), 14)),
                Arguments.of("B-step observation arrives after the filter", outcome(Outcome.B_STEP_IMMUNE,
                        Evidence.AUTHORITATIVE, new Movement(16, IN, IN), 14)));
    }

    @Test
    void bStepContactUsesTheExactPreImmunityDecisionTick() {
        Key phase = attack.openTell(0, 16, 19, RAY);
        clock.set(16);
        assertFalse(attack.resolveDecision(phase, RAY, outcome(Outcome.B_STEP_IMMUNE,
                Evidence.PRE_IMMUNITY_COLLISION, new Movement(15, IN, IN), 14)));
        assertTrue(attack.resolveDecision(phase, RAY, outcome(Outcome.B_STEP_IMMUNE,
                Evidence.PRE_IMMUNITY_COLLISION, new Movement(16, IN, IN), 14)));
        assertEquals(Outcome.B_STEP_IMMUNE, ledger.consumeBest(PLAYER, Level.OVERWORLD, 16).orElseThrow().outcome());
    }

    @Test
    void blastUsesTheSphereInsteadOfItsEnclosingBox() {
        AABB corner = IN.move(0.6, 0, 1.9);
        assertTrue(AREA.intersects(corner));
        assertFalse(BLAST.intersects(corner));
        assertTrue(BLAST.intersects(IN));

        Key phase = attack.openTell(0, 16, 16, BLAST);
        clock.set(16);
        assertTrue(attack.resolveDecision(phase, BLAST,
                exit(PLAYER, 14, IN, corner), exit(OTHER_PLAYER, 14, corner, OUT)));
        assertEquals(phase, ledger.consumeBest(PLAYER, Level.OVERWORLD, 16).orElseThrow().key());
        assertTrue(ledger.consumeBest(OTHER_PLAYER, Level.OVERWORLD, 16).isEmpty());
    }

    @Test
    void rayIncludesEndpointsAndStopsAtTheBoundedSegment() {
        assertTrue(RAY.intersects(new AABB(-1, 0, -1, 1, 2, 1)));
        assertTrue(RAY.intersects(new AABB(3, 0, -1, 4, 2, 1)));
        assertTrue(new Ray(RAY.to(), RAY.from()).intersects(IN));
        assertFalse(RAY.intersects(IN.move(3, 0, 0)));
    }

    @Test
    void invalidGeometryAndUnsafeEvidenceCannotBePublished() {
        assertThrows(IllegalArgumentException.class, () -> new Ray(Vec3.ZERO, Vec3.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new Ray(Vec3.ZERO, new Vec3(Double.NaN, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> new Area(new AABB(0, 0, 0, 0, 1, 1)));
        assertThrows(IllegalArgumentException.class, () -> new Blast(Vec3.ZERO, Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> new PersistentThreats(ledger,
                new Source(SOURCE.adapter(), null, ATTACKER, Level.OVERWORLD), clock::get));

        Key phase = attack.openTell(0, 16, 16, RAY);
        clock.set(16);
        AABB invalid = new AABB(Double.NaN, 0, 0, 2, 2, 2);
        assertFalse(attack.resolveDecision(phase, RAY, exit(PLAYER, 14, IN, invalid)));
        assertEquals(Stage.COMMITTED, ledger.event(phase).orElseThrow().stage());
        assertTrue(ledger.consumeBest(PLAYER, Level.OVERWORLD, 16).isEmpty());
    }

    @Test
    void cancellationEndsTheAttackAndLeavesOtherAuthoritiesIntact() {
        Key phase = attack.openTell(0, 16, 16, RAY);
        var other = new PersistentThreats(ledger, SOURCE, clock::get);
        Key unaffected = other.openTell(0, 16, 16, AREA);
        clock.set(15);
        attack.cancel();
        assertEquals(Stage.EXPIRED, ledger.event(phase).orElseThrow().stage());
        assertEquals(Stage.COMMITTED, ledger.event(unaffected).orElseThrow().stage());
        clock.set(16);
        assertFalse(attack.resolveDecision(phase, RAY));
        assertTrue(other.resolveDecision(unaffected, AREA));
        clock.set(17);
        assertNull(attack.openTell(1, 18, 18, RAY));
    }

    @Test
    void disablingRevokesTheAdapterWithoutRevivingItsExistingAttacks() {
        Key phase = attack.openTell(0, 16, 16, RAY);
        var sibling = new PersistentThreats(ledger, SOURCE, clock::get);
        Key siblingPhase = sibling.openTell(0, 16, 16, AREA);
        Source independentSource = new Source("independent/test", ATTACKER, ATTACKER, Level.OVERWORLD);
        var independent = new PersistentThreats(ledger, independentSource, clock::get);
        Key independentPhase = independent.openTell(0, 16, 16, AREA);

        clock.set(15);
        attack.disable();
        assertTrue(ledger.event(phase).isEmpty());
        assertTrue(ledger.event(siblingPhase).isEmpty());
        assertEquals(Stage.COMMITTED, ledger.event(independentPhase).orElseThrow().stage());
        var fresh = new PersistentThreats(ledger, SOURCE, clock::get);
        assertNull(fresh.openTell(0, 17, 17, RAY));

        clock.set(16);
        ledger.setAdapterEnabled(SOURCE.adapter(), true, 16);
        assertFalse(attack.resolveDecision(phase, RAY));
        assertFalse(sibling.resolveDecision(siblingPhase, AREA));
        assertTrue(independent.resolveDecision(independentPhase, AREA));
        clock.set(17);
        assertNull(attack.openTell(1, 18, 18, RAY));
        assertNull(sibling.openTell(1, 18, 18, AREA));
        assertNotNull(fresh.openTell(0, 18, 18, RAY));
    }

    @Test
    void cancellationDuringCommitPublicationRevokesThePendingPhase() {
        var owner = new AtomicReference<PersistentThreats>();
        var observed = new ThreatLedger(event -> {
            if (event.stage() == Stage.COMMITTED) owner.get().cancel();
        });
        owner.set(new PersistentThreats(observed, SOURCE, clock::get));
        assertNull(owner.get().openTell(0, 16, 16, RAY));
        assertEquals(Stage.EXPIRED, observed.events().getFirst().stage());
    }

    private static Observation exit(UUID player, long tick, AABB before, AABB after) {
        return new Observation(player, Relationship.HOSTILE, Obstruction.CLEAR, Outcome.GEOMETRIC_AVOIDANCE,
                Evidence.GEOMETRIC_COUNTERFACTUAL, new Movement(tick, before, after), UNKNOWN_TICK);
    }

    private static Observation geometric(Obstruction obstruction, Relationship relationship, Movement movement) {
        return new Observation(PLAYER, relationship, obstruction, Outcome.GEOMETRIC_AVOIDANCE,
                Evidence.GEOMETRIC_COUNTERFACTUAL, movement, UNKNOWN_TICK);
    }

    private static Observation outcome(Outcome outcome, Evidence evidence, Movement movement, long bStep) {
        return new Observation(PLAYER, Relationship.HOSTILE, Obstruction.CLEAR, outcome, evidence, movement, bStep);
    }
}
