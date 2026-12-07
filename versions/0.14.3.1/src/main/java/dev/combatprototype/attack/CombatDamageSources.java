package dev.combatprototype.attack;

import dev.combatprototype.CombatMod;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;

/** Normal hurt/armor/events/attribution; only these scheduled skill nodes bypass vanilla hit cooldown. */
public final class CombatDamageSources {
    public static final ResourceKey<DamageType> WALL = key("punch_wall");
    public static final ResourceKey<DamageType> GRAB = key("grab_punch");
    public static final ResourceKey<DamageType> GRAB_HELD = key("grab_punch_held");
    public static final ResourceKey<DamageType> DIMENSION_CUT = key("dimension_cut");
    public static final ResourceKey<DamageType> SUSANOO = key("susanoo");
    public static final ResourceKey<DamageType> BODYSLAM = key("bodyslam");
    private static ResourceKey<DamageType> key(String path) {
        return ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(CombatMod.ID, path));
    }
    public static DamageSource wall(ServerPlayer attacker) { return attacker.damageSources().source(WALL, attacker); }
    public static DamageSource grab(ServerPlayer attacker) { return attacker.damageSources().source(GRAB, attacker); }
    public static DamageSource grabHeld(ServerPlayer attacker) { return attacker.damageSources().source(GRAB_HELD, attacker); }
    public static DamageSource dimensionCut(ServerPlayer attacker) { return attacker.damageSources().source(DIMENSION_CUT, attacker); }
    public static DamageSource susanoo(ServerPlayer attacker) { return attacker.damageSources().source(SUSANOO, attacker); }
    public static DamageSource bodyslam(ServerPlayer attacker) { return attacker.damageSources().source(BODYSLAM, attacker); }
    private CombatDamageSources() {}
}
