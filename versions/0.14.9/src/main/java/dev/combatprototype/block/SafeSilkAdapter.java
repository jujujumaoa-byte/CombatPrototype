package dev.combatprototype.block;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Opt-in contract for special blocks. The adapter must establish that these exact loot stacks
 * preserve all relevant block data and that onDestroyedByPlayer/destroy cannot emit duplicate
 * inventory contents. It must not mutate the world, block entity, or loot during validation.
 * Merely attaching arbitrary block-entity NBT to an item is not a safety proof.
 */
@FunctionalInterface
public interface SafeSilkAdapter {
    boolean isSafe(ServerLevel level, BlockPos pos, BlockState state, BlockEntity blockEntity, List<ItemStack> silkDrops);
}
