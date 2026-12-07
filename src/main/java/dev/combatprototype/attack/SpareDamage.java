package dev.combatprototype.attack;

import dev.combatprototype.defense.ParryManager;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.neoforged.neoforge.common.damagesource.DamageContainer;

/** Constrains one permitted damage node after armor, effects and absorption. */
public final class SpareDamage {
    private static final ThreadLocal<Hit> CURRENT = new ThreadLocal<>();
    private static final float FLOOR = 1.0F;
    public enum Skill { FINISHER, GRAB }
    public record Origin(ServerPlayer actor, UUID defense, long sessionToken, Skill skill) {}

    public static final class Hit {
        private final LivingEntity target;
        private final DamageSource source;
        private int depth;
        private boolean capped;

        private Hit(LivingEntity target, DamageSource source) {
            this.target = target;
            this.source = source;
        }
    }

    public static boolean hurt(Entity struck, LivingEntity core, DamageSource source, float damage, Origin spare) {
        if (source.getEntity() instanceof ServerPlayer player && source.getDirectEntity() == player
                && (source.is(DamageTypes.PLAYER_ATTACK) || source.is(CombatDamageSources.GRAB)
                    || source.is(CombatDamageSources.GRAB_HELD)) && CombatTargets.legal(player, struck, core))
            return RevoltAttackResult.observeNative(player, core, source, () -> hurtWithSpare(struck, core, source, damage, spare));
        return hurtWithSpare(struck, core, source, damage, spare);
    }

    private static boolean hurtWithSpare(Entity struck, LivingEntity core, DamageSource source, float damage, Origin spare) {
        if (spare == null) return struck.hurt(source, damage);
        if (struck != core || !hasVanillaHealthPipeline(core)) {
            CombatDiagnostics.log("Spare damage refused for unsupported health pipeline: struck={} core={}", struck.getType(), core.getType());
            return false;
        }
        var previous = CURRENT.get();
        var hit = new Hit(core, source);
        CURRENT.set(hit);
        try {
            boolean accepted = struck.hurt(source, damage);
            if (accepted && hit.capped && core.getHealth() == FLOOR) SpareRecords.record(spare, core, ParryManager.clock(spare.actor));
            return accepted;
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }

    private static boolean hasVanillaHealthPipeline(LivingEntity target) {
        return !(target instanceof EnderDragon) && target.getClass().getPackageName().startsWith("net.minecraft.")
                && "minecraft".equals(BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).getNamespace());
    }

    public static Hit enterHurt(LivingEntity target, DamageSource source) {
        var hit = CURRENT.get();
        if (hit == null || hit.target != target || hit.source != source) return null;
        hit.depth++;
        return hit;
    }

    public static void exitHurt(Hit hit) {
        if (hit != null) hit.depth--;
    }

    /** The same amount reaches the tracker, health write, and Post listeners. */
    public static float limit(LivingEntity target, DamageContainer container, float proposed) {
        var hit = CURRENT.get();
        if (hit == null || hit.target != target || hit.source != container.getSource() || hit.depth != 1 || !(proposed > 0))
            return proposed;
        float allowed = Math.max(0, target.getHealth() - FLOOR);
        if (proposed <= allowed) return proposed;
        hit.capped = true;
        container.setNewDamage(allowed);
        return allowed;
    }

    private SpareDamage() {}
}
