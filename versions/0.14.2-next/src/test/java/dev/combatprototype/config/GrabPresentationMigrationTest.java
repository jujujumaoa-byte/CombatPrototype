package dev.combatprototype.config;

import com.electronwill.nightconfig.core.Config;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GrabPresentationMigrationTest {
    @Test void appliesOnlyTheConfirmedGrabRevisionAndLeavesOtherSkillsAlone() {
        var c=Config.inMemory();c.set("timeStopGrab.rangeBlocks",3.0);c.set("timeStopGrab.punchIntervalTicks",4);
        c.set("parry.phaseLastTick",13);c.set("crossbowLock.searchRangeBlocks",96.0);c.set("charge.punchChargeTicks",50);
        assertTrue(GrabPresentationMigration.migrate(c));
        assertEquals(5.0,c.<Double>get("timeStopGrab.rangeBlocks"));assertEquals(10.0,c.<Double>get("timeStopGrab.punchDamage"));
        assertEquals(3,c.<Integer>get("timeStopGrab.punchCount"));assertEquals(14,c.<Integer>get("timeStopGrab.firstHitDelayTicks"));
        assertEquals(18,c.<Integer>get("timeStopGrab.punchIntervalTicks"));assertEquals(8,c.<Integer>get("timeStopGrab.pullTicks"));
        assertEquals(13,c.<Integer>get("parry.phaseLastTick"));assertEquals(96.0,c.<Double>get("crossbowLock.searchRangeBlocks"));assertEquals(50,c.<Integer>get("charge.punchChargeTicks"));
    }
    @Test void neverResetsLaterCustomSettingsOrAFutureRevision() {
        var c=Config.inMemory();GrabPresentationMigration.migrate(c);c.set("timeStopGrab.punchIntervalTicks",20);
        assertFalse(GrabPresentationMigration.migrate(c));assertEquals(20,c.<Integer>get("timeStopGrab.punchIntervalTicks"));
        c.set("timeStopGrab.presentationRevision",2);c.set("timeStopGrab.rangeBlocks",6.0);
        assertFalse(GrabPresentationMigration.migrate(c));assertEquals(6.0,c.<Double>get("timeStopGrab.rangeBlocks"));
    }
}
