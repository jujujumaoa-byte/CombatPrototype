package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.network.ParryClockProbePayload;
import dev.combatprototype.network.ParryClockReplyPayload;
import dev.combatprototype.network.ParryInputPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageSixNetworkGameTests {
    @GameTest(template = "empty", timeoutTicks = 20)
    public static void inputAndClockWirePayloadsRetainEpochNonceAndTick(GameTestHelper h) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            var input = new ParryInputPayload(Long.MAX_VALUE, ParryInputPayload.PRESS, 234, 9876);
            var probe = new ParryClockProbePayload(9876, 123, 234, h.getLevel().dimension().location());
            var reply = new ParryClockReplyPayload(9876, 123, 234);
            ParryInputPayload.CODEC.encode(buffer, input);
            ParryClockProbePayload.CODEC.encode(buffer, probe);
            ParryClockReplyPayload.CODEC.encode(buffer, reply);
            h.assertTrue(input.equals(ParryInputPayload.CODEC.decode(buffer)), "Input lost its connection epoch or tick");
            h.assertTrue(probe.equals(ParryClockProbePayload.CODEC.decode(buffer)), "Probe lost identity, dimension or server tick");
            h.assertTrue(reply.equals(ParryClockReplyPayload.CODEC.decode(buffer)), "Reply lost the exact echoed server tick");
            h.assertTrue(!buffer.isReadable(), "Payload codec left an unexpected wire field");
            h.succeed();
        } finally { buffer.release(); }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void serverRejectsFabricatedClockEchoAndItsReplayedNonce(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            var probe = ParryClockSync.probe(f.player);
            h.assertTrue(!ParryClockSync.reply(f.player, new ParryClockReplyPayload(probe.epoch(), probe.nonce(), probe.serverTick() + 1)),
                    "Server accepted a clock value it never sent for this nonce");
            h.assertTrue(!ParryClockSync.ready(f.player), "Forged echo established historical authority");
            h.assertTrue(!ParryClockSync.reply(f.player, new ParryClockReplyPayload(probe.epoch(), probe.nonce(), probe.serverTick())),
                    "Consumed malformed nonce was accepted on replay");
            var fresh = ParryClockSync.probe(f.player);
            h.assertTrue(ParryClockSync.reply(f.player, new ParryClockReplyPayload(fresh.epoch(), fresh.nonce(), fresh.serverTick())),
                    "A genuinely fresh server beacon could not calibrate");
            h.assertTrue(ParryClockSync.ready(f.player), "Valid beacon did not establish the server clock");
            h.succeed();
        }
    }
    private StageSixNetworkGameTests() {}
}
