package dev.combatprototype.attack;

import dev.combatprototype.aim.AimGeometry;
import dev.combatprototype.aim.CombatAim;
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
    record Contact(Result result, boolean effectiveNativeHit, boolean revoltSettled) {}

    public static Result resolve(ServerPlayer attacker, Entity struck, ForcedHealthDamage.Target target, float direct) {
        return resolve(attacker,struck,target,NORMAL_DAMAGE,direct);
    }
    public static Result resolve(ServerPlayer attacker, Entity struck, ForcedHealthDamage.Target target,float physical,float direct) {
        return resolveContact(attacker, struck, target, physical, direct, visible(attacker, struck), false).result();
    }

    static boolean visible(ServerPlayer attacker, Entity struck) {
        return struck.level() == attacker.level() && AimGeometry.visiblePoint(attacker, struck.getBoundingBox(),
                attacker.getEyePosition(), CombatAim.look(attacker), -1.000001) != null;
    }

    static Contact resolveContact(ServerPlayer attacker, Entity struck, ForcedHealthDamage.Target target,
                                  float physical, float direct, boolean visible, boolean fullCharge) {
        var core = target.core();
        float amount = physical + direct;
        if (!attacker.isAlive() || CombatStatus.blocksActions(attacker) || StunManager.isStunned(attacker)
                || !ForcedHealthDamage.valid(attacker, core, amount) || !CombatTargets.legal(attacker, struck, core)
                || !target.equals(ForcedHealthDamage.resolve(struck)))
            return new Contact(Result.REJECTED, false, false);
        var source = attacker.damageSources().playerAttack(attacker);
        if (ForcedHealthDamage.immune(core, source, amount)) return new Contact(Result.REJECTED, false, false);
        if (core instanceof ServerPlayer player && (ParryManager.interceptBasicForcedContact(player, source, amount)
                || ParryManager.interceptLive(player, source))) return new Contact(Result.REJECTED, false, false);
        try (var hit = CombatHitScope.open(core, source, true)) {
            float before = core.getHealth();
            boolean accepted = struck.hurt(source, amount);
            if (hit.wasDefended()) return new Contact(Result.REJECTED, false, false);
            if (hit.wasLethal() || !core.isAlive() || core.isRemoved() || core.level() != attacker.level())
                return new Contact(Result.TERMINAL, false, false);
            boolean effectiveNativeHit = hit.effectiveNative(accepted);
            boolean revoltSettled = effectiveNativeHit && visible && CombatTargets.legal(attacker, struck, core)
                    && target.equals(ForcedHealthDamage.resolve(struck))
                    && RevoltAttackResult.settle(attacker, struck, core, fullCharge);
            return new Contact(core.getHealth() < before ? Result.HIT : Result.REJECTED, effectiveNativeHit, revoltSettled);
        }
    }
}
