package dev.combatprototype.gametest;

import com.mojang.authlib.GameProfile;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.network.ChargeInputPayload;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Development-only registration is gated by NeoForge GameTestHooks, never run on a production server. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageOneGameTests {
    private static final BlockPos TEST_POS = new BlockPos(2, 1, 2);

    private static ServerPlayer player(GameTestHelper helper) {
        var player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "CombatTest"));
        BlockPos pos = helper.absolutePos(TEST_POS);
        player.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        player.setGameMode(GameType.SURVIVAL);
        player.setShiftKeyDown(false);
        player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        return player;
    }

    private static void input(ServerPlayer player, long token, byte action) {
        ChargeManager.handle(player, new ChargeInputPayload(token, action, -1));
    }

    private static void cleanup(ServerPlayer player) {
        ChargeManager.cancel(player);
        // Fake players do not disconnect themselves. Clear connection token history explicitly.
        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
    }

    private static void assertNear(GameTestHelper helper, double actual, double expected, String message) {
        helper.assertTrue(Math.abs(actual - expected) < 0.000001, message + ": " + actual + " != " + expected);
    }

    private static void assertMining(GameTestHelper helper, ServerPlayer player, boolean allowed) {
        BlockPos pos = helper.absolutePos(TEST_POS.below());
        for (var action : PlayerInteractEvent.LeftClickBlock.Action.values()) {
            var event = new PlayerInteractEvent.LeftClickBlock(player, pos, Direction.UP, action);
            NeoForge.EVENT_BUS.post(event);
            boolean shouldCancel = !allowed && action != PlayerInteractEvent.LeftClickBlock.Action.ABORT;
            helper.assertTrue(event.isCanceled() == shouldCancel, "LeftClickBlock policy failed for " + action);
        }
        var breaking = new BlockEvent.BreakEvent(helper.getLevel(), pos, Blocks.STONE.defaultBlockState(), player);
        NeoForge.EVENT_BUS.post(breaking);
        helper.assertTrue(breaking.isCanceled() == !allowed, "BreakEvent policy mismatch");
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void miningRulesSurvivalAndCreative(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        try {
            for (GameType mode : new GameType[]{GameType.SURVIVAL, GameType.CREATIVE}) {
                player.setGameMode(mode);
                player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                player.setShiftKeyDown(false);
                assertMining(helper, player, false);
                player.setShiftKeyDown(true);
                assertMining(helper, player, true);
                player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
                assertMining(helper, player, false);
                player.setShiftKeyDown(false);
                assertMining(helper, player, false);
                player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_PICKAXE));
                assertMining(helper, player, true);
            }
            // Exercise the actual creative destruction path, not just a synthetic event.
            BlockPos pos = helper.absolutePos(TEST_POS.below());
            helper.getLevel().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            player.setShiftKeyDown(false);
            helper.assertTrue(!player.gameMode.destroyBlock(pos), "Creative barehand destruction bypassed policy");
            helper.assertTrue(helper.getLevel().getBlockState(pos).is(Blocks.STONE), "Denied block changed");
            player.setShiftKeyDown(true);
            helper.assertTrue(player.gameMode.destroyBlock(pos), "Crouching empty hand could not destroy block");
            helper.assertTrue(helper.getLevel().getBlockState(pos).isAir(), "Allowed creative destruction failed");
            helper.succeed();
        } finally {
            cleanup(player);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void chargeMultipliesEffectiveSpeedAndRestoresIt(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        ResourceLocation additive = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "test_add_speed");
        ResourceLocation multiplicative = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "test_multiply_speed");
        speed.addTransientModifier(new AttributeModifier(additive, 0.05, AttributeModifier.Operation.ADD_VALUE));
        speed.addTransientModifier(new AttributeModifier(multiplicative, 0.25, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        try {
            double baseline = speed.getValue();
            player.setSprinting(true);
            helper.assertTrue(player.isSprinting() && speed.getValue() > baseline, "Sprint setup failed before charge");
            input(player, 1, ChargeInputPayload.START);
            helper.assertTrue(ChargeManager.isCharging(player), "Valid standing charge did not start");
            helper.assertTrue(!player.isSprinting(), "Charge did not stop sprinting");
            assertNear(helper, speed.getValue(), baseline * CombatConfig.PUNCH_CHARGE_SPEED_MULTIPLIER.get(), "Charge multiplier");
            // LivingEntity#setSprinting also modifies the speed attribute. Guarding only Entity's
            // flag setter would leave this modifier behind even if isSprinting() returned false.
            player.setSprinting(true);
            helper.assertTrue(!player.isSprinting(), "Sprint could be restarted during charge");
            assertNear(helper, speed.getValue(), baseline * CombatConfig.PUNCH_CHARGE_SPEED_MULTIPLIER.get(), "Rejected sprint re-added its speed modifier");
            input(player, 1, ChargeInputPayload.START);
            assertNear(helper, speed.getValue(), baseline * CombatConfig.PUNCH_CHARGE_SPEED_MULTIPLIER.get(), "Duplicate start stacked penalty");
            helper.assertTrue(speed.getModifier(additive) != null && speed.getModifier(multiplicative) != null, "Other movement modifiers were removed");
            input(player, 1, ChargeInputPayload.CANCEL);
            helper.assertTrue(!ChargeManager.isCharging(player), "Cancel retained charge");
            assertNear(helper, speed.getValue(), baseline, "Cancel did not restore effective speed");
            player.setSprinting(true);
            helper.assertTrue(player.isSprinting() && speed.getValue() > baseline, "Sprint remained disabled after charge");
            player.setSprinting(false);
            helper.succeed();
        } finally {
            cleanup(player);
            speed.removeModifier(additive);
            speed.removeModifier(multiplicative);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void jumpGuardPreservesExternalVelocity(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        try {
            Vec3 external = new Vec3(0.7, 0.3, -0.2);
            player.setDeltaMovement(external);
            input(player, 1, ChargeInputPayload.START);
            player.jumpFromGround();
            helper.assertTrue(player.getDeltaMovement().equals(external), "Charge jump guard rewrote external knockback/gravity velocity");
            input(player, 1, ChargeInputPayload.CANCEL);
            player.setDeltaMovement(Vec3.ZERO);
            player.jumpFromGround();
            helper.assertTrue(player.getDeltaMovement().y > 0, "Jump stayed disabled after cancel");
            helper.succeed();
        } finally {
            cleanup(player);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void sameSwordInDifferentSlotCancelsCharge(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        try {
            player.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
            player.getInventory().setItem(1, new ItemStack(Items.IRON_SWORD));
            player.getInventory().selected = 0;
            input(player, 1, ChargeInputPayload.START);
            helper.assertTrue(ChargeManager.isCharging(player), "Sword charge did not start");
            player.getInventory().selected = 1;
            ChargeManager.tick(new PlayerTickEvent.Pre(player));
            helper.assertTrue(!ChargeManager.isCharging(player), "Identical sword in another slot retained charge");
            helper.assertTrue(player.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(ChargeControl.SPEED_ID) == null, "Weapon change left speed penalty");
            input(player, 2, ChargeInputPayload.START);
            player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_PICKAXE));
            ChargeManager.tick(new PlayerTickEvent.Pre(player));
            helper.assertTrue(!ChargeManager.isCharging(player), "Changing weapon kind retained charge");
            helper.succeed();
        } finally {
            cleanup(player);
        }
    }

    public static final class ReleaseObserver {
        final ServerPlayer player;
        int ordinaryAttacks;
        int chargedReleases;
        int chargedTicks;

        ReleaseObserver(ServerPlayer player) { this.player = player; }

        @SubscribeEvent
        public void onAttack(AttackEntityEvent event) {
            if (event.getEntity() == player) ordinaryAttacks++;
        }

        @SubscribeEvent
        public void onCharge(ChargedAttackReleasedEvent event) {
            if (event.player() == player) {
                chargedReleases++;
                chargedTicks = event.chargedTicks();
            }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void ordinaryReleaseAndReplayOnlyAttackOnce(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        Zombie target = new Zombie(EntityType.ZOMBIE, helper.getLevel());
        target.setNoAi(true);
        target.moveTo(player.getX(), player.getY(), player.getZ() + 2, 0, 0);
        helper.getLevel().addFreshEntity(target);
        ReleaseObserver observer = new ReleaseObserver(player);
        NeoForge.EVENT_BUS.register(observer);
        try {
            input(player, 1, ChargeInputPayload.START);
            var release = new ChargeInputPayload(1, ChargeInputPayload.RELEASE, target.getId());
            ChargeManager.handle(player, release);
            ChargeManager.handle(player, release);
            input(player, 1, ChargeInputPayload.START);
            ChargeManager.handle(player, release);
            helper.assertTrue(observer.ordinaryAttacks == 0, "Short release attacked before windup");
        } catch (RuntimeException | Error error) {
            cleanup(player);
            NeoForge.EVENT_BUS.unregister(observer);
            target.discard();
            throw error;
        }
        helper.runAfterDelay(5, () -> {
            try {
                helper.assertTrue(observer.ordinaryAttacks == 1, "Short release/replayed token did not yield exactly one ordinary attack: " + observer.ordinaryAttacks);
                helper.assertTrue(observer.chargedReleases == 0, "Short release incorrectly fired charged hook");
                helper.assertTrue(!ChargeManager.isCharging(player), "Consumed charge remained active");
                helper.succeed();
            } finally {
                cleanup(player);
                NeoForge.EVENT_BUS.unregister(observer);
                target.discard();
            }
        });
    }

    @GameTest(template = "empty", timeoutTicks = 150)
    public static void fullPunchReleaseOnlyFiresChargedHookOnce(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ReleaseObserver observer = new ReleaseObserver(player);
        NeoForge.EVENT_BUS.register(observer);
        input(player, 1, ChargeInputPayload.START);
        int chargeTicks = CombatConfig.PUNCH_CHARGE_TICKS.get();
        helper.runAfterDelay(chargeTicks, () -> {
            input(player, 1, ChargeInputPayload.KEEP_ALIVE);
            input(player, 1, ChargeInputPayload.RELEASE);
            input(player, 1, ChargeInputPayload.RELEASE);
        });
        helper.runAfterDelay(chargeTicks + 5, () -> {
            try {
                helper.assertTrue(observer.chargedReleases == 1, "Full charge did not fire exactly one charged hook");
                helper.assertTrue(observer.ordinaryAttacks == 0, "Full charge also performed ordinary attack");
                helper.assertTrue(observer.chargedTicks >= CombatConfig.PUNCH_CHARGE_TICKS.get(), "Charged event elapsed ticks are wrong");
                helper.succeed();
            } finally {
                cleanup(player);
                NeoForge.EVENT_BUS.unregister(observer);
            }
        });
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void logoutRemovesChargeAndMovementPenalty(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        try {
            input(player, 1, ChargeInputPayload.START);
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
            helper.assertTrue(!ChargeManager.isCharging(player), "Logout retained charge");
            helper.assertTrue(player.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(ChargeControl.SPEED_ID) == null, "Logout left speed penalty");
            input(player, 1, ChargeInputPayload.START);
            helper.assertTrue(ChargeManager.isCharging(player), "Logout did not reset connection token history");
            helper.succeed();
        } finally {
            cleanup(player);
        }
    }

    private StageOneGameTests() {}
}
