package dev.combatprototype.defense;

import dev.combatprototype.attack.CombatTargets;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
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

    /** Control-only nodes still honor the target's incoming protection. */
    public static boolean permitsControl(CombatTargets.Target target, DamageSource source) {
        var core = target.core();
        return !(core instanceof EnderDragon) && !(core instanceof WitherBoss wither && wither.getInvulnerableTicks() > 0)
                && !(core instanceof Player player && player.getAbilities().invulnerable
                        && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY))
                && !target.struck().isInvulnerableTo(source)
                && (core == target.struck() || !core.isInvulnerableTo(source))
                && !DefenseProtection.immuneTo(core, source);
    }

    public static boolean consume(Entity caster, Entity target) {
        var permit = ACTIVE.get();
        if (permit == null || !permit.unused || caster != permit.caster || target != permit.target) return false;
        permit.unused = false;
        return true;
    }

    private DerivedPermission() {}
}
