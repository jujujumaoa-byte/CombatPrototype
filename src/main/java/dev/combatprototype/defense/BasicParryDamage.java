package dev.combatprototype.defense;

import dev.combatprototype.attack.CombatDamageSources;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.mixin.LivingEntityDamageAccess;
import dev.combatprototype.mixin.ServerPlayerDodgeAccess;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;

final class BasicParryDamage {
    static boolean hostile(ServerPlayer player, LivingEntity attacker) {
        return attacker.isAlive() && !attacker.isRemoved() && CombatTargets.permitsCombatCredit(player, attacker)
                && (!(attacker instanceof Player other) || other.canHarmPlayer(player));
    }

    static boolean eligible(ServerPlayer player, DamageSource source, float amount, boolean forced) {
        if (!(source.getEntity() instanceof LivingEntity attacker) || !hostile(player, attacker)
                || source.getDirectEntity() == null || source.getDirectEntity().level() != player.level()
                || !positive(amount) || !instantaneous(source, attacker)
                || ParryDamageRules.classify(player, source) != ParryDamageRules.Kind.DIRECT
                || player.isInvulnerableTo(source)) return false;
        if (forced) return true;
        if (((ServerPlayerDodgeAccess) player).combatprototype$spawnInvulnerability() > 0
                && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return false;
        var access = (LivingEntityDamageAccess) player;
        if (player.invulnerableTime > 10 && !OrdinaryDamage.bypassesCooldown(player, source)
                && !source.is(DamageTypeTags.BYPASSES_COOLDOWN) && amount <= access.combatprototype$lastHurt()) return false;
        if (access.combatprototype$blocked(source) || source.is(DamageTypeTags.IS_FIRE) && player.hasEffect(MobEffects.FIRE_RESISTANCE))
            return false;
        var resistance = player.getEffect(MobEffects.DAMAGE_RESISTANCE);
        return resistance == null || resistance.getAmplifier() < 4 || source.is(DamageTypeTags.BYPASSES_RESISTANCE)
                || source.is(DamageTypeTags.BYPASSES_EFFECTS);
    }

    static boolean positive(float amount) { return Float.isFinite(amount) && amount > 0; }

    private static boolean instantaneous(DamageSource source, LivingEntity attacker) {
        if (source.is(DamageTypeTags.IS_EXPLOSION)) return true;
        if (source.getDirectEntity() instanceof Projectile projectile && projectile.getOwner() == attacker)
            return source.is(DamageTypeTags.IS_PROJECTILE) || source.is(DamageTypes.INDIRECT_MAGIC);
        return source.getDirectEntity() == attacker && (source.is(DamageTypes.MOB_ATTACK)
                || source.is(DamageTypes.MOB_ATTACK_NO_AGGRO) || source.is(DamageTypes.PLAYER_ATTACK)
                || source.is(DamageTypes.SONIC_BOOM) || source.is(CombatDamageSources.WALL)
                || source.is(CombatDamageSources.GRAB) || source.is(CombatDamageSources.GRAB_HELD)
                || source.is(CombatDamageSources.BODYSLAM) || source.is(CombatDamageSources.DIMENSION_CUT)
                || source.is(CombatDamageSources.SUSANOO));
    }

    private BasicParryDamage() {}
}
