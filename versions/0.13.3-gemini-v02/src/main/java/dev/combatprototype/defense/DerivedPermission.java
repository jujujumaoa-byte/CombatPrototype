package dev.combatprototype.defense;

import dev.combatprototype.attack.CombatTargets;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.common.CommonHooks;

/** A single target permission check while a derived action otherwise owns the input. */
public final class DerivedPermission {
    private static final ThreadLocal<Permit> ACTIVE = new ThreadLocal<>();
    private static final class Permit {
        final ServerPlayer caster;
        final Entity target;
        boolean unused = true;
        Permit(ServerPlayer caster, Entity target) {
            this.caster = caster;
            this.target = target;
        }
    }

    public static boolean allowed(ServerPlayer caster, CombatTargets.Target target) {
        if (!CombatTargets.legal(caster, target.struck(), target.core())) return false;
        var previous = ACTIVE.get();
        ACTIVE.set(new Permit(caster, target.struck()));
        try {
            return CommonHooks.onPlayerAttackTarget(caster, target.struck())
                    && CombatTargets.legal(caster, target.struck(), target.core());
        } finally {
            if (previous == null) ACTIVE.remove();
            else ACTIVE.set(previous);
        }
    }

    public static boolean consume(Entity caster, Entity target) {
        var permit = ACTIVE.get();
        if (permit == null || !permit.unused || caster != permit.caster || target != permit.target) return false;
        permit.unused = false;
        return true;
    }

    private DerivedPermission() {}
}
