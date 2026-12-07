package dev.combatprototype.config;

import com.electronwill.nightconfig.core.Config;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CrossbowRangeMigrationTest {
    @Test void upgradesExistingRangesWithoutResettingOtherCombatSettings(){
        Config c=Config.inMemory();c.set("balanceRevision",7);c.set("charge.punchChargeTicks",50);
        c.set("crossbowLock.searchRangeBlocks",24.0);c.set("crossbowLock.maximumTrackingRangeBlocks",48.0);
        assertTrue(CrossbowRangeMigration.migrate(c));assertEquals(64.0,c.<Double>get("crossbowLock.searchRangeBlocks"));
        assertEquals(64.0,c.<Double>get("crossbowLock.maximumTrackingRangeBlocks"));assertEquals(7,c.<Integer>get("balanceRevision"));assertEquals(50,c.<Integer>get("charge.punchChargeTicks"));
    }
    @Test void retainsLargerExistingRangesAndLaterCustomSettings(){
        Config c=Config.inMemory();c.set("crossbowLock.searchRangeBlocks",96.0);c.set("crossbowLock.maximumTrackingRangeBlocks",128.0);
        assertTrue(CrossbowRangeMigration.migrate(c));assertEquals(96.0,c.<Double>get("crossbowLock.searchRangeBlocks"));assertEquals(128.0,c.<Double>get("crossbowLock.maximumTrackingRangeBlocks"));
        c.set("crossbowLock.searchRangeBlocks",80.0);assertFalse(CrossbowRangeMigration.migrate(c));assertEquals(80.0,c.<Double>get("crossbowLock.searchRangeBlocks"));
    }
    @Test void initializesMissingRangesButDoesNotDowngradeFutureSchemas(){
        Config c=Config.inMemory();assertTrue(CrossbowRangeMigration.migrate(c));assertEquals(1,c.<Integer>get("crossbowLock.rangeRevision"));
        assertEquals(64.0,c.<Double>get("crossbowLock.searchRangeBlocks"));
        c.set("crossbowLock.rangeRevision",2);c.set("crossbowLock.searchRangeBlocks",100.0);assertFalse(CrossbowRangeMigration.migrate(c));assertEquals(2,c.<Integer>get("crossbowLock.rangeRevision"));
    }
}
