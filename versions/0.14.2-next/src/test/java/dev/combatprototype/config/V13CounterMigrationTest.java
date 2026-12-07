package dev.combatprototype.config;

import com.electronwill.nightconfig.core.Config;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class V13CounterMigrationTest {
    @Test void upgradesOldDefaultButDoesNotReapplyOrEraseCustomSettings() {
        Config old = Config.inMemory(); old.set("parry.counterTimeStopWindowTicks", 4);
        assertTrue(V13CounterMigration.migrate(old));
        assertEquals(6, old.getInt("parry.counterTimeStopWindowTicks"));
        old.set("parry.counterTimeStopWindowTicks", 4);
        assertFalse(V13CounterMigration.migrate(old)); assertEquals(4, old.getInt("parry.counterTimeStopWindowTicks"));
        Config custom = Config.inMemory(); custom.set("parry.counterTimeStopWindowTicks", 8);
        V13CounterMigration.migrate(custom); assertEquals(8, custom.getInt("parry.counterTimeStopWindowTicks"));
    }
}
