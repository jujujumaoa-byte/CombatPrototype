package dev.combatprototype.attack;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;

/** Describes the server-confirmed attack that owns an impulse, independent of damage buffs. */
public enum KnockbackSource {
    NORMAL(false),
    CHARGED_FULL(true),
    BLACK_FLASH(true),
    DERIVED_SKILL(true);

    private final boolean bypassesResistance;

    KnockbackSource(boolean bypassesResistance) {
        this.bypassesResistance = bypassesResistance;
    }

    public boolean bypassesResistance() {
        return bypassesResistance;
    }

    public double effectiveStrength(LivingEntity target, double strength) {
        return bypassesResistance ? strength : strength * (1.0 - target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE));
    }
}
