package dev.combatprototype.attack;

import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.ParryManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/** One synchronous, server-owned slash contact per resolved health core. The object and its fresh
 * damage source identify this hit, including nested damage callbacks; nothing lives past resolve. */
public final class SlashHit {
    public static final float NORMAL_DAMAGE = 1.0F;
    private SlashHit() {}
    public enum Result { REJECTED, HIT, TERMINAL }

    public static Result resolve(ServerPlayer attacker, Entity struck, ForcedHealthDamage.Target target, float direct) {
        return resolve(attacker,struck,target,NORMAL_DAMAGE,direct);
    }
    public static Result resolve(ServerPlayer attacker, Entity struck, ForcedHealthDamage.Target target,float physical,float direct) {
        var core = target.core();
        if (!attacker.isAlive() || CombatStatus.blocksActions(attacker) || StunManager.isStunned(attacker)
                || !ForcedHealthDamage.valid(attacker, core, direct) || struck.isRemoved() || struck.level() != core.level()) return Result.REJECTED;
        var source = attacker.damageSources().playerAttack(attacker);
        if (ForcedHealthDamage.immune(core, source, direct + physical)) return Result.REJECTED;
        if (core instanceof ServerPlayer player && ParryManager.interceptLive(player, source)) return Result.REJECTED;
        try (var hit = CombatHitScope.open(core, source, true)) {
            float before = core.getHealth();
            struck.hurt(source, physical); // A false return can mean ordinary hurt cooldown, not a parry.
            if (hit.wasDefended()) return Result.REJECTED;
            if (hit.wasLethal() || !core.isAlive() || core.isRemoved() || core.level() != attacker.level())
                return Result.TERMINAL; // Includes vanilla totem or a canceled/replaced death. Never attack the new life.
            boolean lost = core.getHealth() < before;
            boolean committed = ForcedHealthDamage.commit(attacker, target, direct, source, !hit.countedNormal());
            if (committed && !hit.sentFeedback() && !core.isRemoved()) core.level().broadcastDamageEvent(core, source);
            return committed || lost ? Result.HIT : Result.REJECTED;
        }
    }
}
