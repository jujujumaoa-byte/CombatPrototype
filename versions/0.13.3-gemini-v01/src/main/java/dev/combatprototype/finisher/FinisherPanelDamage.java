package dev.combatprototype.finisher;

import java.util.ArrayList;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.NeoForgeMod;

/** Snapshot the item tooltip's damage base, not the current full player attack attribute. */
public final class FinisherPanelDamage {
    public static double snapshot(ServerPlayer player, ItemStack sword) {
        var modifiers = new ArrayList<AttributeModifier>();
        sword.forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> { if (attribute.equals(Attributes.ATTACK_DAMAGE)) modifiers.add(modifier); });
        AttributeModifier base = null;
        for (var modifier : modifiers) if (modifier.id().equals(Item.BASE_ATTACK_DAMAGE_ID)) base = modifier;
        double amount = player.getAttributeBaseValue(Attributes.ATTACK_DAMAGE);
        // Canonical item base matches AttributeUtil's green tooltip line. Noncanonical swords use
        // their item-only modifiers against the same player base, never equipment/potion totals.
        if (base == null) return apply(amount, modifiers);
        amount += base.amount();
        if (NeoForgeMod.shouldMergeAttributeTooltips()) {
            var children = new ArrayList<>(modifiers); children.remove(base); amount = apply(amount, children);
        }
        return Double.isFinite(amount) && amount > 0 ? amount : 0;
    }
    private static double apply(double base, Iterable<AttributeModifier> modifiers) {
        double amount = base;
        for (var modifier : modifiers) switch (modifier.operation()) {
            case ADD_VALUE -> { base = amount + modifier.amount(); amount = base; }
            case ADD_MULTIPLIED_BASE -> amount += modifier.amount() * base;
            case ADD_MULTIPLIED_TOTAL -> amount *= 1 + modifier.amount();
        }
        return Double.isFinite(amount) && amount > 0 ? amount : 0;
    }
    private FinisherPanelDamage() {}
}
