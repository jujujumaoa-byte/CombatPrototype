package dev.combatprototype.config;

import com.electronwill.nightconfig.core.Config;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BalanceMigrationTest {
    @Test void oldWorldOverridesAreMigratedAndRetiredBranchesAreRemoved() {
        Config c = Config.inMemory();
        c.set("charge.punchChargeTicks", 80); c.set("charge.swordChargeTicks", 200);
        c.set("slash.healthLoss", 100.0); c.set("slash.stunTicks", 200);
        c.set("timeStop.durationTicks", 200); c.set("timeStop.radius", 48.0);
        c.set("timeStop.chargeCompensationTicks", 160); c.set("parry.successCooldownTicks", 20);
        c.set("parry.timeStopLastTick", 4); c.set("parry.phaseLastTick", 10); c.set("parry.windowLastTick", 20);
        c.set("evasion.phaseTicks", 40); c.set("weapons.swordItems", java.util.List.of("example:sword"));
        assertTrue(BalanceMigration.migrate(c));
        assertEquals(7, c.<Integer>get("balanceRevision"));
        assertEquals(60, c.<Integer>get("charge.punchChargeTicks"));
        assertEquals(120, c.<Integer>get("charge.swordChargeTicks"));
        assertEquals(60.0, c.<Double>get("slash.healthLoss"));
        assertEquals(60, c.<Integer>get("slash.stunTicks"));
        assertEquals(180, c.<Integer>get("timeStop.durationTicks"));
        assertEquals(60, c.<Integer>get("evasion.phaseTicks"));
        assertEquals(2, c.<Integer>get("parry.timeStopLastTick"));
        assertEquals(13, c.<Integer>get("parry.phaseLastTick"));
        assertEquals(30, c.<Integer>get("parry.windowLastTick"));
        assertEquals(100, c.<Integer>get("parry.timeStopSuccessCooldownTicks"));
        assertEquals(60, c.<Integer>get("parry.phaseSuccessCooldownTicks"));
        assertEquals(40, c.<Integer>get("parry.dodgeSuccessCooldownTicks"));
        assertEquals(20, c.<Integer>get("parry.failureCooldownTicks"));
        assertEquals(5.0, c.<Double>get("punch.wallBonusDamage"));
        assertEquals(40, c.<Integer>get("punch.wallStunTicks"));
        assertFalse(c.contains("timeStop.chargeCompensationTicks")); assertFalse(c.contains("parry.successCooldownTicks"));
        assertEquals(48.0, c.<Double>get("timeStop.radius"));
        assertEquals(java.util.List.of("example:sword"), c.get("weapons.swordItems"));
    }
    @Test void v12ChangesOnlyExplicitBalanceKeysAndMigratesAnExistingWorldOnce() {
        Config c = Config.inMemory();
        BalanceMigration.migrate(c);
        V09Migration.migrate(c);
        c.set("timeStop.radius", 48.0);
        c.set("evasion.phaseTicks", 60);
        c.set("parry.failureCooldownTicks", 20);
        assertTrue(V12BalanceMigration.migrate(c));
        assertEquals(5.0, c.<Double>get("blackFlash.healHealthPoints"));
        assertEquals(500, c.<Integer>get("parry.timeStopSuccessCooldownTicks"));
        assertEquals(300, c.<Integer>get("parry.phaseSuccessCooldownTicks"));
        assertEquals(200, c.<Integer>get("parry.dodgeSuccessCooldownTicks"));
        assertEquals(20, c.<Integer>get("parry.failureCooldownTicks"));
        assertEquals(60, c.<Integer>get("evasion.phaseTicks"));
        assertEquals(48.0, c.<Double>get("timeStop.radius"));
        c.set("parry.phaseSuccessCooldownTicks", 320);
        assertFalse(V12BalanceMigration.migrate(c));
        assertEquals(320, c.<Integer>get("parry.phaseSuccessCooldownTicks"));
    }

    @Test void fiftyTickPunchChoiceIsPreserved() {
        Config c = Config.inMemory(); c.set("charge.punchChargeTicks", 50);
        assertTrue(BalanceMigration.migrate(c)); assertEquals(50, c.<Integer>get("charge.punchChargeTicks"));
    }
    @Test void migratedFileIsIdempotentAndLaterCustomValuesRemain() {
        Config c = Config.inMemory(); assertTrue(BalanceMigration.migrate(c));
        c.set("slash.healthLoss", 72.0); c.set("parry.timeStopSuccessCooldownTicks", 130);
        assertFalse(BalanceMigration.migrate(c));
        assertEquals(72.0, c.<Double>get("slash.healthLoss")); assertEquals(130, c.<Integer>get("parry.timeStopSuccessCooldownTicks"));
    }
}
