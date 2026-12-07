package dev.combatprototype.attack;

import dev.combatprototype.defense.BStepManager;
import dev.combatprototype.playerrage.PlayerRage;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.DoublePredicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.entity.PartEntity;

/** Local native-hurt settlement for an already authorized server action. */
public final class OrdinaryDamage {
    private static final ThreadLocal<Hit> ACTIVE = new ThreadLocal<>();

    public record Receipt(long attackId, UUID coreId, int phase, boolean attempted, boolean accepted,
                          float effectiveHealthLoss, float absorption, boolean protectedHit, boolean duplicate, long reinforcementId) {
        public Receipt(long attackId, UUID coreId, int phase, boolean attempted, boolean accepted,
                       float effectiveHealthLoss, float absorption, boolean protectedHit, boolean duplicate) {
            this(attackId, coreId, phase, attempted, accepted, effectiveHealthLoss, absorption, protectedHit, duplicate, 0);
        }

        public boolean effective() {
            return attempted && accepted && !protectedHit && !duplicate && (effectiveHealthLoss > 0 || absorption > 0);
        }
    }

    private record Reservation(UUID coreId, int phase) {}

    public static final class Ledger {
        private final long attackId;
        private final Set<Reservation> reserved = new HashSet<>();

        public Ledger(long attackId) {
            this.attackId = attackId;
        }

        /** Call synchronously on the server thread with an authorized target and the unchanged native source. */
        public Receipt settle(CombatTargets.Target target, int phase, DamageSource source, BooleanSupplier nativeHurt) {
            return settle(target, phase, source, false, ignored -> nativeHurt.getAsBoolean());
        }

        Receipt settleReinforceable(CombatTargets.Target target, int phase, DamageSource source, DoublePredicate nativeHurt) {
            return settle(target, phase, source, true, nativeHurt);
        }

        private Receipt settle(CombatTargets.Target target, int phase, DamageSource source, boolean reinforceable,
                               DoublePredicate nativeHurt) {
            var core = target.core();
            if (!(core.level() instanceof ServerLevel level) || !level.getServer().isSameThread())
                return notAttempted(target, phase);
            var key = new Reservation(core.getUUID(), phase);
            if (reserved.contains(key)) return new Receipt(attackId, key.coreId(), phase, false, false, 0, 0, false, true);
            if (source == null || !source.is(DamageTypes.PLAYER_ATTACK) || !(source.getEntity() instanceof ServerPlayer player)
                    || source.getDirectEntity() != player || !player.isAlive() || player.isRemoved() || player.isSpectator()
                    || !CombatTargets.legal(player, target.struck(), core)) return notAttempted(target, phase);
            if (target.struck() != core || target.struck() instanceof PartEntity<?>) {
                var resolved = ForcedHealthDamage.resolve(target.struck());
                if (resolved == null || resolved.core() != core) return notAttempted(target, phase);
            }
            reserved.add(key);
            var hit = new Hit(core, source, ACTIVE.get());
            ACTIVE.set(hit);
            try (var reinforcement = reinforceable ? BStepManager.reserveReinforcement(player, attackId) : null) {
                boolean accepted = nativeHurt.test(reinforcement == null ? 0 : reinforcement.damage());
                boolean saved = hit.lethal && (!hit.deathCommitted || core.getHealth() > 0);
                boolean protectedHit = !accepted || saved || (hit.healthLoss <= 0 && hit.absorptionLoss <= 0);
                long reinforcementId = reinforcement == null ? 0 : reinforcement.settle(!protectedHit);
                return new Receipt(attackId, key.coreId(), phase, true, accepted, hit.healthLoss, hit.absorptionLoss,
                        protectedHit, false, reinforcementId);
            } finally {
                if (hit.previous == null) ACTIVE.remove(); else ACTIVE.set(hit.previous);
            }
        }

        Receipt notAttempted(CombatTargets.Target target, int phase) {
            return new Receipt(attackId, target.core().getUUID(), phase, false, false, 0, 0, false, false);
        }
    }

    private static final class Hit {
        final LivingEntity target;
        final DamageSource source;
        final Hit previous;
        boolean entered, running, lethal, deathCommitted;
        float healthLoss, absorptionLoss;

        Hit(LivingEntity target, DamageSource source, Hit previous) {
            this.target = target;
            this.source = source;
            this.previous = previous;
        }

        boolean matches(LivingEntity target, DamageSource source) {
            return this.target == target && this.source == source;
        }
    }

    /** Only the exact running native call may bypass its cooldown or contribute writes. */
    public static boolean bypassesCooldown(LivingEntity target, DamageSource source) {
        return running(target, source) != null;
    }

    private static Hit running(LivingEntity target, DamageSource source) {
        var hit = ACTIVE.get();
        return hit != null && hit.running && hit.matches(target, source) ? hit : null;
    }

    public static boolean enterNativeHurt(LivingEntity target, DamageSource source) {
        var hit = ACTIVE.get();
        if (hit == null) return true;
        for (var previous = hit.previous; previous != null; previous = previous.previous) {
            if (previous.matches(target, source)) return false;
        }
        if (!hit.matches(target, source)) return true;
        if (hit.entered) return false;
        hit.entered = hit.running = true;
        return true;
    }

    public static void exitNativeHurt(LivingEntity target, DamageSource source) {
        var hit = running(target, source);
        if (hit != null) hit.running = false;
    }

    public static boolean tracks(LivingEntity target) {
        for (var hit = ACTIVE.get(); hit != null; hit = hit.previous) {
            if (hit.target == target) return true;
        }
        return false;
    }

    public static void healthWrite(LivingEntity target, DamageSource source, float before, float after) {
        if (!Float.isFinite(before) || !Float.isFinite(after) || !(before > after)) return;
        CombatHitScope.onNativeHealthLoss(target, source);
        PlayerRage.nativeLoss(target, source);
        var hit = running(target, source);
        if (hit != null) {
            hit.healthLoss += before - after;
            if (after <= 0) hit.lethal = true;
        }
    }

    public static void absorptionWrite(LivingEntity target, DamageSource source, float before, float after) {
        if (!Float.isFinite(before) || !Float.isFinite(after) || !(before > after)) return;
        CombatHitScope.onNativeLoss(target, source);
        PlayerRage.nativeLoss(target, source);
        var hit = running(target, source);
        if (hit != null) hit.absorptionLoss += before - after;
    }

    public static void deathCommitted(LivingEntity target, DamageSource source) {
        var hit = running(target, source);
        if (hit != null) hit.deathCommitted = true;
    }

    private OrdinaryDamage() {}
}
