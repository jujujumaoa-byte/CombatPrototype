package dev.combatprototype.rage;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class RageAttackLedgerTest {
    @Test
    void canonicalCoreDedupsAcrossPhasesButOtherCoresAndActionsRemainIndependent() {
        var ledger = new RageAttackLedger<Object>();
        var attack = new Object();
        var next = new Object();
        var core = new UUID(0, 1);
        var otherCore = new UUID(0, 2);

        assertFalse(ledger.reserve(100, attack, core));
        ledger.committed(100, attack);
        assertTrue(ledger.reserve(100, attack, core));
        ledger.committed(100, attack);
        assertFalse(ledger.reserve(100, attack, new UUID(0, 1)));
        assertTrue(ledger.reserve(100, attack, otherCore));
        ledger.committed(101, next);
        assertTrue(ledger.reserve(101, next, core));
        ledger.finished(100, attack);
        assertFalse(ledger.reserve(100, attack, UUID.randomUUID()));
        assertFalse(ledger.reserve(101, next, core));
    }

    @Test
    void newerCommitsAndPruningDoNotRetireAnOlderLiveAttack() {
        var ledger = new RageAttackLedger<Object>();
        var oldAttack = new Object();
        var firstCore = new UUID(0, 1);
        var secondCore = new UUID(0, 2);
        ledger.committed(10, oldAttack);
        assertTrue(ledger.reserve(10, oldAttack, firstCore));
        for (int attackId = 11; attackId < 1011; attackId++) {
            var attack = new Object();
            ledger.committed(attackId, attack);
            assertTrue(ledger.reserve(attackId, attack, firstCore));
            ledger.finished(attackId, attack);
        }
        ledger.pruneAbandoned();
        assertFalse(ledger.reserve(10, oldAttack, firstCore));
        assertTrue(ledger.reserve(10, oldAttack, secondCore));
        ledger.finished(10, oldAttack);
    }
}
