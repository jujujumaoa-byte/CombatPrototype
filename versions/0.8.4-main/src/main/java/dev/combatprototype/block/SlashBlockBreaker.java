package dev.combatprototype.block;

import dev.combatprototype.attack.SlashVolume.Bounds;
import dev.combatprototype.config.CombatConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.GameMasterBlock;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Server-only, single-roll silk loot and successful-removal durability accounting. */
public final class SlashBlockBreaker {
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private record Permission(Player player, BlockPos pos) { }
    private static final ThreadLocal<Permission> SKILL_BREAK = new ThreadLocal<>();
    private static final List<SafeSilkAdapter> ADAPTERS = new CopyOnWriteArrayList<>();

    public static void registerSafeSilkAdapter(SafeSilkAdapter adapter) { ADAPTERS.add(java.util.Objects.requireNonNull(adapter)); }
    public static void unregisterSafeSilkAdapter(SafeSilkAdapter adapter) { ADAPTERS.remove(adapter); }

    /** Exempts only this mod's ordinary mining gate; external protection listeners still run. */
    public static boolean isSkillBreak(Player player, BlockPos pos) {
        Permission permission = SKILL_BREAK.get();
        return permission != null && permission.player == player && permission.pos.equals(pos);
    }

    /** Call on each yaw segment and each progress advance. Repeated calls cannot duplicate removed blocks. */
    public static int sweep(ServerPlayer player, ItemStack sword, Vec3 feet, double fromYaw, double toYaw,
                            double progressFrom, double progressTo) {
        if (sword.isEmpty() || player.getMainHandItem() != sword || !player.isAlive() || player.isSpectator()) return 0;
        double height = CombatConfig.SLASH_HEIGHT.get(), depth = CombatConfig.SLASH_DEPTH.get();
        BladeSweep sweep = new BladeSweep(feet.x, feet.y, feet.z, fromYaw, toYaw, progressFrom, progressTo, height, depth);
        ServerLevel level = player.serverLevel();
        List<BlockPos> candidates = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed((int)Math.floor(feet.x - depth), (int)Math.floor(feet.y),
                (int)Math.floor(feet.z - depth), (int)Math.floor(feet.x + depth),
                (int)Math.ceil(feet.y + height) - 1, (int)Math.floor(feet.z + depth))) {
            if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)) continue;
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            for (AABB shape : state.getShape(level, pos).toAabbs()) {
                AABB box = shape.move(pos);
                if (sweep.intersects(new Bounds(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ))) {
                    candidates.add(pos.immutable());
                    break;
                }
            }
        }
        // Nearer blocks get their cost first; exhausting the sword deterministically ends destruction.
        candidates.sort(java.util.Comparator.comparingDouble(pos -> pos.distToCenterSqr(feet.x, feet.y, feet.z)));
        int broken = 0;
        for (BlockPos pos : candidates) {
            if (sword.isEmpty() || player.getMainHandItem() != sword) break;
            if (breakOne(player, sword, pos)) broken++;
        }
        return broken;
    }

    private static boolean breakOne(ServerPlayer player, ItemStack sword, BlockPos pos) {
        ServerLevel level = player.serverLevel();
        BlockState state = level.getBlockState(pos);
        float hardness = state.getDestroySpeed(level, pos);
        if (!Float.isFinite(hardness) || hardness < 0 || hardness >= CombatConfig.SLASH_BLOCK_HARDNESS_LIMIT.get()
                || state.isAir() || state.getBlock() instanceof BedBlock || state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                || !level.mayInteract(player, pos) || player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer())
                || state.getBlock() instanceof GameMasterBlock && !player.canUseGameMasterBlocks()) return false;
        BlockEntity blockEntity = level.getBlockEntity(pos);
        // fireBlockBreak includes the ordinary creative-sword mining veto. Construct its public event
        // for the skill instead, preserving permission checks above and every external listener below.
        Permission previous = SKILL_BREAK.get();
        SKILL_BREAK.set(new Permission(player, pos));
        BlockEvent.BreakEvent event;
        try { event = NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos, state, player)); }
        finally { if (previous == null) SKILL_BREAK.remove(); else SKILL_BREAK.set(previous); }
        if (event.isCanceled() || sword.isEmpty() || player.getMainHandItem() != sword || !player.isAlive()
                || player.isSpectator() || player.serverLevel() != level || !level.hasChunkAt(pos)
                || level.getBlockState(pos) != state || level.getBlockEntity(pos) != blockEntity
                || !level.getWorldBorder().isWithinBounds(pos) || !level.mayInteract(player, pos)
                || player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer())) {
            if (player.serverLevel() == level && level.hasChunkAt(pos)) {
                player.connection.send(new ClientboundBlockUpdatePacket(pos, level.getBlockState(pos)));
            }
            return false;
        }
        // Protection callbacks can update BE contents/components or swap the held sword. Roll once
        // only after callbacks, from the current data, and never spend somebody else's replacement tool.
        ItemStack silkTool = sword.copy();
        silkTool.enchant(level.registryAccess().registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(Enchantments.SILK_TOUCH), 1);
        List<ItemStack> drops = Block.getDrops(state, level, pos, blockEntity, player, silkTool);
        if (!isSafe(level, pos, state, blockEntity, drops) || !level.hasChunkAt(pos) || level.getBlockState(pos) != state
                || level.getBlockEntity(pos) != blockEntity || sword.isEmpty() || player.getMainHandItem() != sword) return false;
        // The public removal contract can refuse removal; no loot or cost is emitted in that case.
        if (!state.onDestroyedByPlayer(level, pos, player, true, level.getFluidState(pos))) return false;
        // Some custom blocks return true but defer removal to playerDestroy. Safely skip that
        // contract here: a block still present must not yield a drop and become duplicable next tick.
        if (level.getBlockState(pos).is(state.getBlock())) return false;
        state.getBlock().destroy(level, pos, state);
        player.awardStat(Stats.BLOCK_MINED.get(state.getBlock()));
        player.causeFoodExhaustion(0.005F);
        level.levelEvent(player, 2001, pos, Block.getId(state));
        List<ItemEntity> entities = new ArrayList<>();
        if (level.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS) && !level.restoringBlockSnapshots) {
            for (ItemStack drop : drops) {
                if (drop.isEmpty()) continue;
                ItemEntity entity = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, drop.copy());
                entity.setDefaultPickUpDelay();
                entities.add(entity);
            }
        }
        // Single preflight roll, normal NeoForge drop-event processing and vanilla after-break hook.
        CommonHooks.handleBlockDrops(level, pos, state, blockEntity, entities, player, silkTool);
        consumeDurability(player, sword, CombatConfig.SLASH_BLOCK_DURABILITY_COST.get());
        return true;
    }

    private static boolean isSafe(ServerLevel level, BlockPos pos, BlockState state, BlockEntity blockEntity, List<ItemStack> drops) {
        if (drops.size() != 1 || drops.getFirst().isEmpty() || drops.getFirst().getCount() != 1
                || state.getBlock().asItem() == Items.AIR || !drops.getFirst().is(state.getBlock().asItem())) return false;
        if (blockEntity == null) return true;
        // Banners have no inventory/on-remove spill, and their public item method preserves pattern/name components.
        if (blockEntity instanceof BannerBlockEntity banner) {
            return ItemStack.isSameItemSameComponents(drops.getFirst(), banner.getItem());
        }
        for (SafeSilkAdapter adapter : ADAPTERS) {
            // A read-only list alone still exposes mutable ItemStack contents. Isolate validation
            // from the actual single loot roll, and reject approval of a changed candidate.
            List<ItemStack> candidate = drops.stream().map(ItemStack::copy).toList();
            try {
                if (adapter.isSafe(level, pos, state, blockEntity, candidate)) {
                    for (int i = 0; i < drops.size(); i++) {
                        if (candidate.get(i).getCount() != drops.get(i).getCount()
                                || !ItemStack.isSameItemSameComponents(candidate.get(i), drops.get(i))) return false;
                    }
                    return true;
                }
            } catch (RuntimeException error) {
                LOGGER.error("Silk safety adapter {} failed for {}; keeping the block", adapter.getClass().getName(), state.getBlock(), error);
                return false;
            }
        }
        return false;
    }

    private static void consumeDurability(ServerPlayer player, ItemStack sword, int cost) {
        if (cost <= 0 || !sword.isDamageableItem()) return;
        ItemStack before = sword.copy();
        long damage = (long)sword.getDamageValue() + cost;
        if (damage >= sword.getMaxDamage()) {
            var item = sword.getItem();
            sword.shrink(1);
            player.onEquippedItemBroken(item, EquipmentSlot.MAINHAND);
            EventHooks.onPlayerDestroyItem(player, before, InteractionHand.MAIN_HAND);
        } else sword.setDamageValue((int)damage);
        player.inventoryMenu.broadcastChanges();
    }

    private SlashBlockBreaker() { }
}
