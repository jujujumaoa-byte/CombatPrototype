package dev.combatprototype.gametest;

import com.mojang.authlib.GameProfile;
import dev.combatprototype.CombatMod;
import dev.combatprototype.block.SlashBlockBreaker;
import dev.combatprototype.config.CombatConfig;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.level.block.entity.DecoratedPotBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Isolated real-world block removal, loot, permissions, data and exact durability checks. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageThreeBlockGameTests {
    private static final String ARENA = "stage_two_arena";

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void throwingSilkAdapterKeepsDataBlockAndDoesNotCrashSkill(GameTestHelper helper) {
        checkSilkAdapterBoundary(helper, 0);
    }
    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void mutatingSilkLootCandidateCannotChangeActualLootRoll(GameTestHelper helper) {
        checkSilkAdapterBoundary(helper, 1);
    }
    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void explicitSafeEmptyPotAdapterStillAllowsOneDropAndExactCost(GameTestHelper helper) {
        checkSilkAdapterBoundary(helper, 2);
    }
    private static void checkSilkAdapterBoundary(GameTestHelper helper, int mode) {
        ServerPlayer player = player(helper);
        BlockPos pos = helper.absolutePos(new BlockPos(8, 1, 6));
        helper.getLevel().setBlockAndUpdate(pos, Blocks.DECORATED_POT.defaultBlockState());
        var before = helper.getLevel().getBlockEntity(pos);
        int[] calls = {0};
        dev.combatprototype.block.SafeSilkAdapter adapter = (level, at, state, data, drops) -> {
            if (!at.equals(pos)) return false;
            calls[0]++;
            if (mode == 0) throw new IllegalStateException("expected silk validation failure");
            if (mode == 1) drops.getFirst().setCount(2);
            return true; // The accepted case is this exact empty vanilla pot only.
        };
        SlashBlockBreaker.registerSafeSilkAdapter(adapter);
        try {
            helper.assertTrue(slash(player) == (mode == 2 ? 1 : 0), "Adapter boundary changed break result");
            helper.assertTrue(calls[0] == 1, "Expected exactly one validation of the actual single loot roll");
            var drops = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(.6));
            if (mode == 2) {
                helper.assertTrue(helper.getLevel().getBlockState(pos).isAir() && drops.size() == 1
                        && drops.getFirst().getItem().is(Items.DECORATED_POT) && drops.getFirst().getItem().getCount() == 1,
                        "Proven safe empty pot was duplicated or lost");
                helper.assertTrue(player.getMainHandItem().getDamageValue() == CombatConfig.SLASH_BLOCK_DURABILITY_COST.get(), "Wrong accepted-block durability");
            } else {
                helper.assertTrue(helper.getLevel().getBlockEntity(pos) == before && drops.isEmpty()
                        && player.getMainHandItem().getDamageValue() == 0, "Failed safety check removed data, emitted loot or charged durability");
            }
            helper.succeed();
        } finally { SlashBlockBreaker.unregisterSafeSilkAdapter(adapter); cleanup(helper, player); }
    }

    private static ServerPlayer player(GameTestHelper helper) {
        ServerPlayer player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "SlashBlocks"));
        Vec3 feet = helper.absoluteVec(new Vec3(8.5, 1, 2.5));
        player.moveTo(feet.x, feet.y, feet.z, 0, 0);
        player.setGameMode(GameType.SURVIVAL);
        player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
        return player;
    }

    private static int slash(ServerPlayer player) {
        return SlashBlockBreaker.sweep(player, player.getMainHandItem(), player.position(), 0, 0, 0, 1);
    }

    private static void cleanup(GameTestHelper helper, ServerPlayer player) {
        AABB arena = new AABB(Vec3.atLowerCornerOf(helper.absolutePos(BlockPos.ZERO)),
                Vec3.atLowerCornerOf(helper.absolutePos(new BlockPos(16, 8, 16))));
        helper.getLevel().getEntitiesOfClass(ItemEntity.class, arena).forEach(ItemEntity::discard);
        player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void bladeBreaksSilkGlassAndCostsFiveForEachSuccess(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        BlockPos center = helper.absolutePos(new BlockPos(8, 2, 6));
        BlockPos beside = center.east();
        helper.getLevel().setBlockAndUpdate(center, Blocks.GLASS.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(beside, Blocks.GLASS.defaultBlockState());
        try {
            helper.assertTrue(slash(player) == 1, "Expected one actual blade block, not the entire damage volume");
            helper.assertTrue(helper.getLevel().getBlockState(center).isAir(), "Glass was not removed");
            helper.assertTrue(helper.getLevel().getBlockState(beside).is(Blocks.GLASS), "Blade cleared a lateral block outside its path");
            helper.assertTrue(player.getMainHandItem().getDamageValue() == CombatConfig.SLASH_BLOCK_DURABILITY_COST.get(), "Wrong successful-block cost");
            var drops = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(center).inflate(0.6));
            helper.assertTrue(drops.size() == 1 && drops.getFirst().getItem().is(Items.GLASS)
                    && drops.getFirst().getItem().getCount() == 1, "Expected one silk glass drop");
            helper.assertTrue(slash(player) == 0, "Repeated path duplicated a removed block");
            helper.assertTrue(player.getMainHandItem().getDamageValue() == CombatConfig.SLASH_BLOCK_DURABILITY_COST.get(), "Empty repeat cost durability");
            helper.succeed();
        } finally { cleanup(helper, player); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void hardnessStoneAndNegativeAndNonSilkBlocksAreSkipped(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        BlockPos stone = helper.absolutePos(new BlockPos(8, 1, 4));
        BlockPos bedrock = stone.south();
        BlockPos flowerPot = stone.south(2);
        helper.getLevel().setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(bedrock, Blocks.BEDROCK.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(flowerPot, Blocks.POTTED_DANDELION.defaultBlockState());
        try {
            helper.assertTrue(slash(player) == 0, "Hardness threshold/negative or unsafe multi-drop block was broken");
            helper.assertTrue(helper.getLevel().getBlockState(stone).is(Blocks.STONE), "Hardness exactly 1.5 must not break");
            helper.assertTrue(helper.getLevel().getBlockState(bedrock).is(Blocks.BEDROCK), "Negative hardness was broken");
            helper.assertTrue(helper.getLevel().getBlockState(flowerPot).is(Blocks.POTTED_DANDELION), "Unsafe multi-item silk result was broken");
            helper.assertTrue(player.getMainHandItem().getDamageValue() == 0, "Skipped blocks cost durability");
            helper.succeed();
        } finally { cleanup(helper, player); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void externalProtectionEventCancelsSkillButOrdinarySwordMiningStaysBlocked(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        BlockPos pos = helper.absolutePos(new BlockPos(8, 2, 6));
        helper.getLevel().setBlockAndUpdate(pos, Blocks.GLASS.defaultBlockState());
        Consumer<BlockEvent.BreakEvent> protection = event -> {
            if (event.getPlayer() == player && event.getPos().equals(pos)) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(protection);
        try {
            helper.assertTrue(slash(player) == 0, "Skill bypassed external protection cancellation");
            helper.assertTrue(helper.getLevel().getBlockState(pos).is(Blocks.GLASS), "Protected block removed");
            helper.assertTrue(player.getMainHandItem().getDamageValue() == 0, "Protected block cost durability");
        } finally { NeoForge.EVENT_BUS.unregister(protection); }
        try {
            var normal = NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(helper.getLevel(), pos, helper.getLevel().getBlockState(pos), player));
            helper.assertTrue(normal.isCanceled(), "Skill exemption leaked into ordinary sword mining");
            helper.succeed();
        } finally { cleanup(helper, player); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void swordBreakingStopsFurtherBlocksAndChargesExactCostEvenWithUnbreaking(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack sword = player.getMainHandItem();
        sword.enchant(helper.getLevel().registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                .getHolderOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING), 3);
        sword.setDamageValue(sword.getMaxDamage() - 1);
        BlockPos near = helper.absolutePos(new BlockPos(8, 2, 4));
        BlockPos far = near.south(2);
        helper.getLevel().setBlockAndUpdate(near, Blocks.GLASS.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(far, Blocks.GLASS.defaultBlockState());
        try {
            helper.assertTrue(slash(player) == 1, "Broken sword should stop after the first successful block");
            helper.assertTrue(player.getMainHandItem().isEmpty(), "Sword durability exhaustion did not break tool");
            helper.assertTrue(helper.getLevel().getBlockState(near).isAir(), "Nearest block should consume last durability");
            helper.assertTrue(helper.getLevel().getBlockState(far).is(Blocks.GLASS), "Destruction continued after sword broke");
            helper.succeed();
        } finally { cleanup(helper, player); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void supportedBannerPreservesCustomNameInSingleDrop(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        BlockPos pos = helper.absolutePos(new BlockPos(8, 1, 6));
        helper.getLevel().setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(pos, Blocks.WHITE_BANNER.defaultBlockState());
        BannerBlockEntity banner = (BannerBlockEntity)helper.getLevel().getBlockEntity(pos);
        ItemStack named = new ItemStack(Items.WHITE_BANNER);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Slash preserved banner"));
        banner.fromItem(named, DyeColor.WHITE);
        try {
            helper.assertTrue(slash(player) == 1, "Safe banner component preservation was not accepted");
            var drops = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(0.6));
            helper.assertTrue(drops.size() == 1 && drops.getFirst().getItem().is(Items.WHITE_BANNER), "Banner drop duplicated or missing");
            helper.assertTrue(Component.literal("Slash preserved banner").equals(drops.getFirst().getItem().get(DataComponents.CUSTOM_NAME)), "Banner custom-name component lost");
            helper.succeed();
        } finally { cleanup(helper, player); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void unknownDataBlockIsKeptWithoutDropsOrCost(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        BlockPos pos = helper.absolutePos(new BlockPos(8, 1, 6));
        helper.getLevel().setBlockAndUpdate(pos, Blocks.DECORATED_POT.defaultBlockState());
        try {
            var before = helper.getLevel().getBlockEntity(pos);
            helper.assertTrue(before instanceof DecoratedPotBlockEntity, "Pot fixture has no block entity");
            helper.assertTrue(slash(player) == 0, "Unproven data-bearing block must be kept");
            helper.assertTrue(helper.getLevel().getBlockEntity(pos) == before, "Unsafe block entity was removed/replaced");
            helper.assertTrue(player.getMainHandItem().getDamageValue() == 0, "Skipped data block cost durability");
            helper.assertTrue(helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(0.6)).isEmpty(), "Skipped block emitted loot");
            helper.succeed();
        } finally { cleanup(helper, player); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void creativeSkillStillBreaksGlassAndPaysConfirmedDurabilityCost(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        player.setGameMode(GameType.CREATIVE);
        BlockPos pos = helper.absolutePos(new BlockPos(8, 2, 6));
        helper.getLevel().setBlockAndUpdate(pos, Blocks.GLASS.defaultBlockState());
        try {
            helper.assertTrue(slash(player) == 1, "Creative sword mining veto incorrectly canceled skill destruction");
            helper.assertTrue(player.getMainHandItem().getDamageValue() == CombatConfig.SLASH_BLOCK_DURABILITY_COST.get(), "Creative skill did not pay its explicit block cost");
            helper.succeed();
        } finally { cleanup(helper, player); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void protectionCallbackReplacingSwordPreventsBreakLootAndCost(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack original = player.getMainHandItem();
        ItemStack replacement = new ItemStack(Items.IRON_SWORD);
        BlockPos pos = helper.absolutePos(new BlockPos(8, 2, 6));
        helper.getLevel().setBlockAndUpdate(pos, Blocks.GLASS.defaultBlockState());
        Consumer<BlockEvent.BreakEvent> swap = event -> {
            if (event.getPlayer() == player && event.getPos().equals(pos)) {
                player.setItemSlot(EquipmentSlot.MAINHAND, replacement);
            }
        };
        NeoForge.EVENT_BUS.addListener(swap);
        try {
            helper.assertTrue(slash(player) == 0, "A protection callback changing swords must invalidate this break");
            helper.assertTrue(helper.getLevel().getBlockState(pos).is(Blocks.GLASS), "Block was broken with an invalidated sword reference");
            helper.assertTrue(original.getDamageValue() == 0 && replacement.getDamageValue() == 0, "Invalidated break charged either sword");
            helper.assertTrue(helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(0.6)).isEmpty(), "Invalidated break emitted loot");
            helper.succeed();
        } finally {
            NeoForge.EVENT_BUS.unregister(swap);
            cleanup(helper, player);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void protectionCallbackUpdatingBannerUsesLatestComponentsForSingleLootRoll(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        BlockPos pos = helper.absolutePos(new BlockPos(8, 1, 6));
        helper.getLevel().setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(pos, Blocks.WHITE_BANNER.defaultBlockState());
        BannerBlockEntity banner = (BannerBlockEntity)helper.getLevel().getBlockEntity(pos);
        ItemStack before = new ItemStack(Items.WHITE_BANNER);
        before.set(DataComponents.CUSTOM_NAME, Component.literal("Before permission callback"));
        banner.fromItem(before, DyeColor.WHITE);
        Consumer<BlockEvent.BreakEvent> rename = event -> {
            if (event.getPlayer() == player && event.getPos().equals(pos)) {
                ItemStack updated = new ItemStack(Items.WHITE_BANNER);
                updated.set(DataComponents.CUSTOM_NAME, Component.literal("After permission callback"));
                banner.fromItem(updated, DyeColor.WHITE);
            }
        };
        NeoForge.EVENT_BUS.addListener(rename);
        try {
            helper.assertTrue(slash(player) == 1, "Updated safe banner should remain eligible");
            var drops = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(0.6));
            helper.assertTrue(drops.size() == 1 && drops.getFirst().getItem().getCount() == 1, "Expected one nonduplicated banner drop");
            helper.assertTrue(Component.literal("After permission callback").equals(drops.getFirst().getItem().get(DataComponents.CUSTOM_NAME)), "Pre-event loot lost the callback's newer BE data");
            helper.assertTrue(player.getMainHandItem().getDamageValue() == CombatConfig.SLASH_BLOCK_DURABILITY_COST.get(), "Successful updated-data break must pay exactly one cost");
            helper.succeed();
        } finally {
            NeoForge.EVENT_BUS.unregister(rename);
            cleanup(helper, player);
        }
    }
}
