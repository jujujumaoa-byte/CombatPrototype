package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryEligibilityHistory;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.network.ParryClockProbePayload;
import dev.combatprototype.network.ParryClockReplyPayload;
import dev.combatprototype.network.ParryInputPayload;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real native writes/events, with no manual eligibility observations after the transition under test. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageSixEligibilityGameTests {
    private static ParryClockProbePayload calibrate(GameTestHelper h, ServerPlayer player) {
        var probe = ParryClockSync.probe(player);
        h.assertTrue(ParryClockSync.reply(player, new ParryClockReplyPayload(probe.epoch(), probe.nonce(), probe.serverTick())),
                "A genuine echoed server beacon failed to calibrate");
        return probe;
    }
    private static boolean eligibleNow(ServerPlayer player) {
        return ParryEligibilityHistory.eligibleAt(player, ParryManager.clock(player));
    }
    private static void submit(ServerPlayer player, ParryClockProbePayload probe, long token) {
        ParryManager.handle(player, new ParryInputPayload(token, ParryInputPayload.PRESS, probe.serverTick(), probe.epoch()));
    }
    private static void sword(ServerPlayer player) { player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD)); }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void mainHandRoundTripRejectsHistoricalRefundThenRecoversNextTick(GameTestHelper h) {
        var f = new StageFourParryGameTests.Fixture(h, true);
        sword(f.player);
        var oldProbe = calibrate(h, f.player);
        f.player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_PICKAXE));
        sword(f.player);
        h.assertTrue(ParryManager.eligibleForParry(f.player) && !eligibleNow(f.player),
                "A same-tick tool-to-sword round trip erased the ineligible interval");
        f.hurt(); submit(f.player, oldProbe, 1);
        h.assertTrue(f.player.getHealth() == 95 && f.provider.starts == 0,
                "A restored sword falsely authorized an input from an ineligible tick");
        h.runAfterDelay(1, () -> {
            try {
                var fresh = calibrate(h, f.player);
                h.assertTrue(eligibleNow(f.player), "A prior ineligible tick permanently poisoned future input");
                f.hurt(); submit(f.player, fresh, 2);
                h.assertTrue(f.player.getHealth() == 95 && f.provider.starts == 1,
                        "Fresh qualified input did not refund only its own later hit");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void firstObservedToolToSwordWriteRetainsTheBeforeState(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            f.player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_PICKAXE));
            ParryEligibilityHistory.clear(f.player);
            sword(f.player);
            h.assertTrue(ParryManager.eligibleForParry(f.player) && !eligibleNow(f.player),
                    "Only observing after a setter manufactured qualified history before that write");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void selectedInventoryWritesRetainTransientToolEligibility(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            sword(f.player); calibrate(h, f.player);
            int selected = f.player.getInventory().selected;
            f.player.getInventory().setItem(selected, new ItemStack(Items.IRON_PICKAXE));
            f.player.getInventory().setItem(selected, new ItemStack(Items.IRON_SWORD));
            h.assertTrue(ParryManager.eligibleForParry(f.player) && !eligibleNow(f.player),
                    "Inventory.setItem bypassed the same-tick hand history");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void nonSelectedInventoryWriteKeepsQualifiedHandEligible(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            sword(f.player); calibrate(h, f.player);
            f.player.getInventory().setItem((f.player.getInventory().selected + 1) % 9, new ItemStack(Items.IRON_PICKAXE));
            h.assertTrue(eligibleNow(f.player), "An unrelated inventory slot incorrectly disabled the sword hand");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void actualSelectedSlotPacketsCannotHideAToolRoundTrip(GameTestHelper h) {
        ServerPlayer player = StageFiveEvasionGameTests.player(h);
        try {
            player.getInventory().selected = 0;
            player.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
            player.getInventory().setItem(1, new ItemStack(Items.IRON_PICKAXE));
            calibrate(h, player);
            player.connection.handleSetCarriedItem(new ServerboundSetCarriedItemPacket(1));
            player.connection.handleSetCarriedItem(new ServerboundSetCarriedItemPacket(0));
            h.assertTrue(player.getInventory().selected == 0 && ParryManager.eligibleForParry(player) && !eligibleNow(player),
                    "Real selected-slot handler lost the transient tool state");
            h.succeed();
        } finally { StageFiveEvasionGameTests.cleanup(player); }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void invalidSelectedSlotPacketDoesNotInventIneligibility(GameTestHelper h) {
        ServerPlayer player = StageFiveEvasionGameTests.player(h);
        try {
            sword(player); calibrate(h, player);
            int selected = player.getInventory().selected;
            player.connection.handleSetCarriedItem(new ServerboundSetCarriedItemPacket(9));
            h.assertTrue(player.getInventory().selected == selected && eligibleNow(player),
                    "A rejected slot packet altered the actual hand or its history");
            h.succeed();
        } finally { StageFiveEvasionGameTests.cleanup(player); }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void actualContainerOpenCloseKeepsAnIneligibleTickUntilNextTick(GameTestHelper h) {
        var f = new StageFourParryGameTests.Fixture(h, false);
        calibrate(h, f.player);
        var opened = f.player.openMenu(new SimpleMenuProvider((id, inventory, player) -> ChestMenu.threeRows(id, inventory), Component.literal("Eligibility test")));
        h.assertTrue(opened.isPresent() && !eligibleNow(f.player), "Native container-open event missed ineligibility");
        f.player.closeContainer();
        h.assertTrue(f.player.containerMenu == f.player.inventoryMenu && !eligibleNow(f.player),
                "Closing a real container erased the same tick's ineligible interval");
        h.runAfterDelay(1, () -> {
            try { calibrate(h, f.player); h.assertTrue(eligibleNow(f.player), "Closed container remained ineligible next tick"); h.succeed(); }
            finally { f.close(); }
        });
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void failedMenuCreationDoesNotInventAnOpenContainer(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            calibrate(h, f.player);
            var opened = f.player.openMenu(new SimpleMenuProvider((id, inventory, player) -> null, Component.literal("No container")));
            h.assertTrue(opened.isEmpty() && f.player.containerMenu == f.player.inventoryMenu && eligibleNow(f.player),
                    "A failed menu creation polluted eligibility without opening anything");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void stunStartAndEndInOneTickCannotAuthorizeOldInput(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            calibrate(h, f.player);
            StunManager.stun(f.player, 20);
            h.assertTrue(!eligibleNow(f.player), "Stun start did not publish ineligibility");
            StunManager.cancel(f.player);
            h.assertTrue(ParryManager.eligibleForParry(f.player) && !eligibleNow(f.player), "Ending stun erased the ineligible tick");
            h.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void freezeStartAndEndInOneTickCannotAuthorizeOldInput(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            calibrate(h, f.player);
            UUID source = UUID.randomUUID();
            try {
                h.assertTrue(EntityFreezeManager.addSource(f.player, source), "Freeze source failed to start");
                h.assertTrue(!eligibleNow(f.player), "Freeze start did not publish ineligibility");
                EntityFreezeManager.removeSource(f.player, source);
                h.assertTrue(ParryManager.eligibleForParry(f.player) && !eligibleNow(f.player), "Thaw erased the ineligible tick");
                h.succeed();
            } finally { EntityFreezeManager.removeSource(f.player, source); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void realPhaseStartAndCancelInOneTickRetainHistoricalIneligibility(GameTestHelper h) {
        var f = new StageFourParryGameTests.Fixture(h, false);
        ParryEffects.register(f.providerId, new ParryEffects.Provider() {
            @Override public boolean supports(ServerPlayer player, ParryOutcome outcome) { return player == f.player; }
            @Override public ParryEffects.RunningEffect start(ServerPlayer player, ParryOutcome outcome) { return BuiltinDefenseEffects.activate(player, outcome); }
        });
        f.press(1);
        h.runAfterDelay(5, () -> {
            try {
                f.hurt();
                h.assertTrue(EvasiveEffects.isPhased(f.player) && !eligibleNow(f.player), "Actual phase start did not publish ineligibility");
                f.press(2);
                h.assertTrue(!EvasiveEffects.isPhased(f.player) && ParryManager.eligibleForParry(f.player) && !eligibleNow(f.player),
                        "Phase cancel erased its ineligible interval or failed to restore ordinary eligibility");
                h.runAfterDelay(1, () -> {
                    try { calibrate(h, f.player); h.assertTrue(eligibleNow(f.player), "Ended phase poisoned the next tick"); h.succeed(); }
                    finally { f.close(); }
                });
            } catch (RuntimeException | Error failure) { f.close(); throw failure; }
        });
    }
    private StageSixEligibilityGameTests() {}
}
