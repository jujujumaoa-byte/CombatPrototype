package dev.combatprototype.compatibility;

import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.crossbow.CrossbowLock;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** Classifies by data pack tags and configurable IDs rather than hardcoded sword classes. */
public final class WeaponClassifier {
    public static ChargeKind classify(ItemStack stack) {
        if (stack.isEmpty()) {
            return ChargeKind.PUNCH;
        }
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        if (CombatConfig.SWORD_ITEMS.get().contains(itemId)) {
            return ChargeKind.SWORD;
        }
        for (String tagId : CombatConfig.SWORD_TAGS.get()) {
            ResourceLocation id = ResourceLocation.tryParse(tagId);
            if (id != null && stack.is(TagKey.create(Registries.ITEM, id))) {
                return ChargeKind.SWORD;
            }
        }
        return ChargeKind.NONE;
    }

    public static boolean mayMine(Player player) {
        if (CrossbowLock.canStart(player)) return false;
        return switch (classify(player.getMainHandItem())) {
            case NONE -> true;
            case PUNCH -> player.isShiftKeyDown();
            case SWORD -> false;
            case CROSSBOW -> throw new IllegalStateException("Crossbows are classified only for left charge");
        };
    }

    /** Keep right-use/parry classification unchanged: a crossbow remains an ordinary usable item. */
    public static ChargeKind classifyCharge(Player player) {
        return CrossbowLock.canStart(player) ? ChargeKind.CROSSBOW : classify(player.getMainHandItem());
    }

    private WeaponClassifier() {}
}
