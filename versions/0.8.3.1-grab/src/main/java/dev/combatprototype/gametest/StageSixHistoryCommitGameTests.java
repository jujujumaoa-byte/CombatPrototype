package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.network.ParryClockReplyPayload;
import dev.combatprototype.network.ParryInputPayload;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageSixHistoryCommitGameTests {
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void ownedCleanupRequiresAnActualCommittedClaimAndRunsOnlyOnce(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            var probe = ParryClockSync.probe(f.player);
            h.assertTrue(ParryClockSync.reply(f.player, new ParryClockReplyPayload(probe.epoch(), probe.nonce(), probe.serverTick())),
                    "A real server clock echo could not calibrate");
            f.hurt();
            var ledger = ParryDamageHistory.ledger(f.player);
            var hit = ledger.hits().getFirst();
            var context = hit.context();
            var cleaned = new AtomicInteger();
            h.assertTrue(ParryDamageHistory.attachCompensationCleanup(f.player, context.source(), context.caller(), cleaned::incrementAndGet),
                    "The exact completed hit could not retain its owned cleanup");
            h.assertTrue(!ParryDamageHistory.completeCompensation(f.player, context) && cleaned.get() == 0,
                    "An unclaimed hit released its owned state");
            var aborted = ledger.reserve(hit);
            h.assertTrue(ledger.abort(aborted), "Could not abort the test reservation");
            h.assertTrue(!ParryDamageHistory.completeCompensation(f.player, context) && cleaned.get() == 0,
                    "An aborted claim released its owned state");
            ParryManager.handle(f.player, new ParryInputPayload(1, ParryInputPayload.PRESS, probe.serverTick(), probe.epoch()));
            h.assertTrue(f.provider.starts == 1 && f.player.getHealth() == 100 && ledger.isCommitted(hit) && cleaned.get() == 1,
                    "Successful effect and claim did not commit exactly one health refund and cleanup");
            h.assertTrue(!ParryDamageHistory.completeCompensation(f.player, context) && cleaned.get() == 1,
                    "Repeating a committed cleanup consumed owned state twice");
            h.succeed();
        }
    }
    private StageSixHistoryCommitGameTests() {}
}
