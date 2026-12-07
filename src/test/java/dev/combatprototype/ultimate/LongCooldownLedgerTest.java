package dev.combatprototype.ultimate;

import dev.combatprototype.ultimate.LongCooldownLedger.Kind;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LongCooldownLedgerTest {
    private static final UUID PLAYER = new UUID(1, 1);
    private static final UUID OTHER = new UUID(1, 2);

    @Test void independentDomainsAndSharedUltimateExpireAtTheirExactBoundaries() {
        var ledger = new LongCooldownLedger();
        assertEquals(0, ledger.remaining(PLAYER, Kind.VOID, 99));
        ledger.start(PLAYER, Kind.VOID, 100);
        assertEquals(900, ledger.remaining(PLAYER, Kind.VOID, 100));
        assertEquals(0, ledger.remaining(PLAYER, Kind.GARDEN, 100));
        assertEquals(0, ledger.remaining(PLAYER, Kind.ULTIMATE, 100));

        ledger.start(PLAYER, Kind.GARDEN, 200);
        ledger.start(PLAYER, Kind.ULTIMATE, 300);
        assertEquals(700, ledger.remaining(PLAYER, Kind.VOID, 300));
        assertEquals(1400, ledger.remaining(PLAYER, Kind.GARDEN, 300));
        assertEquals(1800, ledger.remaining(PLAYER, Kind.ULTIMATE, 300));
        assertEquals(0, ledger.remaining(OTHER, Kind.ULTIMATE, 300));

        assertEquals(1, ledger.remaining(PLAYER, Kind.VOID, 999));
        assertEquals(0, ledger.remaining(PLAYER, Kind.VOID, 1000));
        assertEquals(1, ledger.remaining(PLAYER, Kind.GARDEN, 1699));
        assertEquals(0, ledger.remaining(PLAYER, Kind.GARDEN, 1700));
        assertEquals(1, ledger.remaining(PLAYER, Kind.ULTIMATE, 2099));
        assertEquals(0, ledger.remaining(PLAYER, Kind.ULTIMATE, 2100));
    }

    @Test void offlineWorldTicksCountAndSavedWorldTickRetainsRemainingAcrossRestart() throws IOException {
        var ledger = new LongCooldownLedger();
        long effectEnd = 10_000;
        for (var kind : Kind.values()) ledger.start(PLAYER, kind, effectEnd);

        long worldTickAfterPlayerDisconnect = effectEnd + 120;
        assertEquals(780, ledger.remaining(PLAYER, Kind.VOID, worldTickAfterPlayerDisconnect));
        assertEquals(1380, ledger.remaining(PLAYER, Kind.GARDEN, worldTickAfterPlayerDisconnect));
        assertEquals(1680, ledger.remaining(PLAYER, Kind.ULTIMATE, worldTickAfterPlayerDisconnect));

        var tag = ledger.save(new CompoundTag(), null);
        tag.putLong("WorldTick", worldTickAfterPlayerDisconnect);
        var bytes = new ByteArrayOutputStream();
        NbtIo.write(tag, new DataOutputStream(bytes));
        var loaded = NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        var restarted = new LongCooldownLedger(loaded);
        long restoredWorldTick = loaded.getLong("WorldTick");
        assertEquals(780, restarted.remaining(PLAYER, Kind.VOID, restoredWorldTick));
        assertEquals(1380, restarted.remaining(PLAYER, Kind.GARDEN, restoredWorldTick));
        assertEquals(1680, restarted.remaining(PLAYER, Kind.ULTIMATE, restoredWorldTick));
        assertEquals(680, restarted.remaining(PLAYER, Kind.ULTIMATE, restoredWorldTick + 1000));
    }

    @Test void migrationCarriesLongerRemainingLegacyDeadlineWithoutExtendingIt() {
        var ledger = new LongCooldownLedger();
        assertEquals(0, ledger.carryLegacyUltimate(PLAYER, 1000, 1000, 600));
        assertEquals(2500, ledger.carryLegacyUltimate(PLAYER, 1000, 2300, 2500));
        assertEquals(1300, ledger.remaining(PLAYER, Kind.ULTIMATE, 1200));
        assertEquals(2500, ledger.carryLegacyUltimate(PLAYER, 1200, 2300, 2500));
        assertEquals(0, ledger.remaining(PLAYER, Kind.GARDEN, 1200));

        ledger.start(PLAYER, Kind.ULTIMATE, 2500);
        assertEquals(4300, ledger.carryLegacyUltimate(PLAYER, 2500, 2300, 2500));
    }

    @Test void resetAndPruningRemoveOnlyTheirOwnDeadlines() {
        var ledger = new LongCooldownLedger();
        ledger.start(PLAYER, Kind.VOID, 100);
        ledger.start(PLAYER, Kind.GARDEN, 100);
        ledger.start(PLAYER, Kind.ULTIMATE, 100);
        ledger.start(OTHER, Kind.VOID, 200);
        ledger.clear(PLAYER, Kind.ULTIMATE);
        assertEquals(0, ledger.deadline(PLAYER, Kind.ULTIMATE));
        ledger.prune(1000);
        assertEquals(0, ledger.deadline(PLAYER, Kind.VOID));
        assertEquals(600, ledger.remaining(PLAYER, Kind.GARDEN, 1000));
        assertEquals(100, ledger.remaining(OTHER, Kind.VOID, 1000));
        ledger.prune(1600);
        assertTrue(ledger.save(new CompoundTag(), null).getCompound("Players").isEmpty());
    }
}
