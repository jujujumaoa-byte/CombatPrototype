package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.input.ServerInputArbiter;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.CombatNetworking;
import dev.combatprototype.network.InputContextInvalidationPayload;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class InputContextGameTests {
    @GameTest(template = "stage_two_arena", batch = "input_context_invalidation")
    public static void clientBoundaryCancelsInputWithInventoryMenuStillActive(GameTestHelper helper) {
        try (var fixture = new StageSevenGrabGameTests.Fixture(helper, EntityType.ZOMBIE)) {
            ServerPlayer player = fixture.player;
            chargeInput(player, 1, ChargeInputPayload.START);
            helper.assertTrue(ChargeManager.isCharging(player), "First press must start charging");
            helper.assertTrue(player.containerMenu == player.inventoryMenu, "Client-only context must not open a server container");

            ServerInputArbiter.updateClientContext(player, new InputContextInvalidationPayload(2, true));
            helper.assertTrue(!ChargeManager.isCharging(player), "Context boundary must cancel the authoritative charge");
            chargeInput(player, 1, ChargeInputPayload.RELEASE);
            chargeInput(player, 2, ChargeInputPayload.START);
            helper.assertTrue(!ChargeManager.isCharging(player) && fixture.attackEvents == 0,
                    "Old release and delayed press must not start or settle an attack");

            chargeInput(player, 3, ChargeInputPayload.START);
            helper.assertTrue(!ChargeManager.isCharging(player), "A new press must be rejected while gameplay is blocked");

            ServerInputArbiter.updateClientContext(player, new InputContextInvalidationPayload(4, false));
            chargeInput(player, 3, ChargeInputPayload.START);
            helper.assertTrue(!ChargeManager.isCharging(player), "A press from the blocked context cannot replay after reopening");

            chargeInput(player, 5, ChargeInputPayload.START);
            ServerInputArbiter.updateClientContext(player, new InputContextInvalidationPayload(2, true));
            helper.assertTrue(ChargeManager.isCharging(player), "A repeated block must preserve the newer press");
            chargeInput(player, 5, ChargeInputPayload.CANCEL);
            chargeInput(player, 6, ChargeInputPayload.START);
            helper.assertTrue(ChargeManager.isCharging(player), "A stale block must not close the restored context");
            helper.succeed();
        }
    }

    private static void chargeInput(ServerPlayer player, long token, byte action) {
        CombatNetworking.receiveCharge(player, new ChargeInputPayload(token, action, -1), System.nanoTime());
    }
}
