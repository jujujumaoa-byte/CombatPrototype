package dev.combatprototype.threat;

import dev.combatprototype.defense.BasicParryResolvedEvent;
import dev.combatprototype.threat.ThreatEvent.*;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

import static dev.combatprototype.threat.ThreatEvent.UNKNOWN_TICK;
import static org.junit.jupiter.api.Assertions.*;

class RedEyeThreatLedgerTest {
    private static final UUID CORE = new UUID(0, 1);
    private static final UUID WALKER = new UUID(0, 2);
    private static final UUID STEPPER = new UUID(0, 3);
    private static final String ADAPTER = BasicParryResolvedEvent.RED_EYE_ADAPTER;
    private static final Source SOURCE = new Source(ADAPTER, CORE, CORE, Level.OVERWORLD);
    private static final Geometry AREA = new Reach(new AABB(-1, 0, -1, 2, 2, 1));
    private static final AABB INSIDE = new AABB(1, 0, -.3, 1.6, 1.8, .3);
    private static final AABB OUTSIDE = INSIDE.move(0, 0, 2);

    @Test
    void bothDefendersConsumeTheirOwnProofFromTheSameScheduledDecision() {
        var ledger = new ThreatLedger();
        Key warning = ledger.scheduleRedEye(SOURCE, null, 10, 20, AREA);
        var walking = new Observation(WALKER, Relationship.HOSTILE, Obstruction.CLEAR, Outcome.GEOMETRIC_AVOIDANCE,
                Evidence.GEOMETRIC_COUNTERFACTUAL, new Movement(19, INSIDE, OUTSIDE), UNKNOWN_TICK);
        var bStep = new Observation(STEPPER, Relationship.HOSTILE, Obstruction.CLEAR, Outcome.B_STEP_IMMUNE,
                Evidence.PRE_IMMUNITY_COLLISION, new Movement(20, INSIDE, INSIDE), 19);
        assertEquals(20, ledger.event(warning).orElseThrow().decisionTick());
        assertFalse(ledger.resolve(warning, 19, AREA, walking, bStep));
        assertFalse(ledger.resolve(warning, 20, AREA, walking, walking));
        assertTrue(ledger.resolve(warning, 20, AREA, walking, bStep));
        assertFalse(ledger.resolve(warning, 20, AREA, walking));
        assertEquals(warning, ledger.consumeBest(WALKER, Level.OVERWORLD, 20).orElseThrow().key());
        assertEquals(warning, ledger.consumeBest(STEPPER, Level.OVERWORLD, 20).orElseThrow().key());
        assertTrue(ledger.consumeBest(WALKER, Level.OVERWORLD, 20).isEmpty());
        assertEquals(Set.of(WALKER, STEPPER), ledger.event(warning).orElseThrow().consumedPlayers());
        assertEquals(1, ledger.events().size());
    }

    @Test
    void rejectsInvalidWarningTimesBeforePublishingACandidate() {
        var ledger = new ThreatLedger();
        ledger.advance(10);
        assertNull(ledger.scheduleRedEye(SOURCE, null, 9, 20, AREA));
        assertNull(ledger.scheduleRedEye(SOURCE, null, 10, 9, AREA));
        assertNull(ledger.scheduleRedEye(SOURCE, null, 10, UNKNOWN_TICK, AREA));
        assertTrue(ledger.events().isEmpty());
    }

    @Test
    void failedCommitExpiresThePublishedCandidate() {
        var owner = new AtomicReference<ThreatLedger>();
        var ledger = new ThreatLedger(event -> {
            if (event.stage() == Stage.CANDIDATE) owner.get().advance(event.observedTick() + 1);
        });
        owner.set(ledger);

        assertNull(ledger.scheduleRedEye(SOURCE, null, 10, 20, AREA));
        assertEquals(1, ledger.events().size());
        var expired = ledger.events().getFirst();
        assertEquals(Stage.EXPIRED, expired.stage());
        assertEquals(UNKNOWN_TICK, expired.commitmentTick());
        assertFalse(ledger.resolve(expired.key(), 20, AREA));
    }

    @Test
    void revocationDuringCommitPublicationRejectsTheWarning() {
        var owner = new AtomicReference<ThreatLedger>();
        var ledger = new ThreatLedger(event -> {
            if (event.stage() == Stage.COMMITTED) owner.get().setAdapterEnabled(ADAPTER, false, event.commitmentTick());
        });
        owner.set(ledger);

        assertNull(ledger.scheduleRedEye(SOURCE, null, 10, 20, AREA));
        assertTrue(ledger.events().isEmpty());
    }

    @Test
    void requeuedWarningKeepsItsRootAfterExpiryAndDisabledObservationReservesAnIdentity() {
        var ledger = new ThreatLedger();
        ledger.setAdapterEnabled(ADAPTER, false, 10);
        Key unobserved = ledger.scheduleRedEye(SOURCE, null, 10, 20, AREA);
        assertNotNull(unobserved);
        assertTrue(ledger.events().isEmpty());
        ledger.setAdapterEnabled(ADAPTER, true, 12);
        assertFalse(ledger.resolve(unobserved, 20, AREA));
        Key warning = ledger.scheduleRedEye(SOURCE, unobserved, 21, 31, AREA);
        assertEquals(unobserved.attackId(), warning.attackId());
        assertTrue(ledger.expire(warning, 23));
        assertFalse(ledger.resolve(warning, 31, AREA));
        ledger.advance(63);
        assertTrue(ledger.event(warning).isEmpty());
        Key resumed = ledger.scheduleRedEye(SOURCE, warning, 64, 74, AREA);
        assertEquals(new Key(warning.attackId(), warning.phaseId() + 1), resumed);
        assertTrue(ledger.resolve(resumed, 74, AREA));
    }
}
