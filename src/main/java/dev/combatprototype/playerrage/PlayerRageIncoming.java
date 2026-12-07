package dev.combatprototype.playerrage;

import dev.combatprototype.attack.CombatHitScope;
import dev.combatprototype.defense.ParryImpactGuard;
import dev.combatprototype.defense.SusanooManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

/** Evidence owned by a single native hurt call and its exact damage and impulse writes. */
public final class PlayerRageIncoming {
    private static final ThreadLocal<Attempt> HURT = new ThreadLocal<>();
    private static final ThreadLocal<KnockbackCall> KNOCKBACK = new ThreadLocal<>();
    private static final ThreadLocal<Landing> LANDING = new ThreadLocal<>();

    public static final class Attempt {
        private final Attempt previous;
        private final ServerPlayer player;
        private final DamageSource source;
        private final float attemptedDamage;
        private final long landingCause;
        private double absorptionLost;
        private double healthLost;
        private float postHealth;
        private float maxHealth;
        private Entity opponent;
        private long cause;
        private boolean settled;
        private boolean recorded;
        private boolean lethal;
        private boolean deferred;
        private boolean direct;
        private boolean probed;
        private boolean superseded;
        private boolean expectKnockback;

        private Attempt(Attempt previous, ServerPlayer player, DamageSource source, float attemptedDamage, long landingCause) {
            this.previous = previous;
            this.player = player;
            this.source = source;
            this.attemptedDamage = attemptedDamage;
            this.landingCause = landingCause;
        }
    }

    public static final class KnockbackCall {
        private final KnockbackCall previous;
        private final Attempt owner;

        private KnockbackCall(KnockbackCall previous, Attempt owner) {
            this.previous = previous;
            this.owner = owner;
        }
    }

    public static final class Landing {
        private final Landing previous;
        private final ServerPlayer player;
        private final long cause;
        private DamageSource source;
        private boolean claimed;

        private Landing(Landing previous, ServerPlayer player, long cause) {
            this.previous = previous;
            this.player = player;
            this.cause = cause;
        }
    }

    public static Attempt beginHurt(ServerPlayer player, DamageSource source, float attemptedDamage) {
        Landing landing = LANDING.get();
        long cause = 0;
        if (landing != null && landing.player == player && landing.source == source && !landing.claimed) {
            landing.claimed = true;
            cause = landing.cause;
        }
        Attempt attempt = new Attempt(HURT.get(), player, source, attemptedDamage, cause);
        HURT.set(attempt);
        return attempt;
    }

    public static void endHurt(Attempt attempt) {
        try {
            if (attempt.lethal && attempt.player.isAlive()) record(attempt, false, true);
        } finally {
            restore(HURT, attempt.previous);
        }
    }

    public static void absorptionWrite(Player target, DamageSource source, float before, float after) {
        Attempt attempt = current(target, source);
        if (attempt != null && !attempt.settled) attempt.absorptionLost += loss(before, after);
    }

    public static void healthWrite(Player target, DamageSource source, float before, float after) {
        Attempt attempt = current(target, source);
        double lost = loss(before, after);
        if (attempt != null && lost > 0) settle(attempt, lost, after);
    }

    public static void finishDamage(Player target, DamageSource source) {
        Attempt attempt = current(target, source);
        if (attempt != null) settle(attempt, 0, target.getHealth());
    }

    private static void settle(Attempt attempt, double healthLost, float postHealth) {
        if (attempt.settled) return;
        attempt.settled = true;
        if (healthLost == 0 && attempt.absorptionLost == 0) return;
        attempt.healthLost = healthLost;
        attempt.postHealth = postHealth;
        attempt.maxHealth = attempt.player.getMaxHealth();
        attempt.lethal = healthLost > 0 && postHealth <= 0;

        PlayerRageKnockback.clear(attempt.player);
        for (Attempt outer = attempt.previous; outer != null; outer = outer.previous) {
            if (outer.player == attempt.player) outer.superseded = true;
        }
        attribute(attempt);
        if (attempt.lethal) CombatHitScope.onLethal(attempt.player, attempt.source);
        if (attempt.lethal || attempt.cause == 0) return;
        attempt.deferred = CombatHitScope.deferIncomingRage(attempt.player, attempt.source, attempt);
        if (!attempt.deferred) record(attempt, false, false);
    }

    private static void attribute(Attempt attempt) {
        if (excluded(attempt.source) || !PlayerRage.available(attempt.player)) return;
        attempt.opponent = responsible(attempt.source);
        if (attempt.landingCause != 0) attempt.cause = attempt.landingCause;
        else if (PlayerRage.hostile(attempt.player, attempt.opponent)) attempt.cause = PlayerRage.nextCauseId();
    }

    private static void record(Attempt attempt, boolean lethal, boolean rescued) {
        if (attempt.recorded || attempt.cause == 0) return;
        attempt.recorded = true;
        PlayerRage.damage(attempt.player, attempt.cause, attempt.opponent, attempt.healthLost, attempt.absorptionLost,
                attempt.postHealth, attempt.maxHealth, lethal, attempt.landingCause != 0, rescued);
    }

    public static void finishDeferred(Attempt attempt) {
        if (attempt != null && attempt.deferred) record(attempt, false, false);
    }

    public static Attempt beginDirect(ServerPlayer player, DamageSource source, Attempt nativeDamage,
                                      float before, float after, float maxHealth) {
        Attempt attempt = new Attempt(HURT.get(), player, source, 0, 0);
        attempt.direct = true;
        attempt.settled = true;
        attempt.healthLost = loss(before, after);
        attempt.postHealth = after;
        attempt.maxHealth = maxHealth;
        attempt.lethal = attempt.healthLost > 0 && after <= 0;
        if (nativeDamage != null && nativeDamage.player == player && nativeDamage.source == source
                && nativeDamage.deferred && !nativeDamage.recorded) {
            nativeDamage.recorded = true;
            attempt.cause = nativeDamage.cause;
            attempt.opponent = nativeDamage.opponent;
            attempt.healthLost += nativeDamage.healthLost;
            attempt.absorptionLost = nativeDamage.absorptionLost;
        } else if (attempt.healthLost > 0) attribute(attempt);
        HURT.set(attempt);
        if (!attempt.lethal) record(attempt, false, false);
        return attempt;
    }

    private static Attempt terminal(ServerPlayer player, DamageSource source, boolean direct) {
        Attempt attempt = current(player, source);
        return attempt != null && attempt.direct == direct && attempt.lethal && !attempt.recorded ? attempt : null;
    }

    public static boolean tryEmergency(ServerPlayer player, DamageSource source, boolean direct) {
        Attempt attempt = terminal(player, source, direct);
        if (attempt == null || attempt.probed || attempt.cause == 0 || attempt.landingCause != 0
                || !PlayerRage.hostile(player, attempt.opponent)) return false;
        attempt.probed = true;
        boolean committed = PlayerRage.tryLethal(player, source, attempt.cause, attempt.healthLost, attempt.absorptionLost,
                attempt.postHealth, attempt.maxHealth);
        if (committed) attempt.recorded = true;
        return committed;
    }

    public static void finishLethal(ServerPlayer player, DamageSource source, boolean direct, boolean rescued) {
        Attempt attempt = terminal(player, source, direct);
        if (attempt != null) record(attempt, !rescued && attempt.landingCause == 0, rescued);
    }

    private static boolean excluded(DamageSource source) {
        return source.is(DamageTypeTags.BYPASSES_INVULNERABILITY) || source.is(DamageTypes.FELL_OUT_OF_WORLD)
                || source.is(DamageTypes.GENERIC_KILL);
    }

    private static Entity responsible(DamageSource source) {
        if (source.is(DamageTypeTags.IS_FALL)) return null;
        Entity causing = source.getEntity();
        Entity direct = source.getDirectEntity();
        if (direct instanceof Projectile projectile) {
            Entity owner = projectile.getOwner();
            return causing == null || causing == direct || causing == owner ? owner : null;
        }
        return direct == null ? null : causing;
    }

    private static double loss(float before, float after) {
        return Float.isFinite(before) && Float.isFinite(after) && before > after ? (double) before - after : 0;
    }

    private static Attempt current(Player target, DamageSource source) {
        Attempt attempt = HURT.get();
        return attempt != null && attempt.player == target && attempt.source == source ? attempt : null;
    }

    public static Attempt expectHurtKnockback(ServerPlayer player, DamageSource source) {
        Attempt attempt = current(player, source);
        if (attempt == null || !attempt.settled || attempt.lethal || attempt.landingCause != 0 || attempt.superseded
                || excluded(source) || !PlayerRage.available(player)) return null;
        if (attempt.cause == 0 && (attempt.attemptedDamage != 0 || source.is(DamageTypeTags.IS_FALL)
                || ParryImpactGuard.isParried(player, source) || SusanooManager.shieldsKnockback(player)
                || !PlayerRage.hostile(player, responsible(source)))) return null;
        attempt.expectKnockback = true;
        return attempt;
    }

    public static void endHurtKnockback(Attempt attempt) {
        if (attempt != null) attempt.expectKnockback = false;
    }

    public static KnockbackCall beginKnockback(ServerPlayer player) {
        Attempt attempt = HURT.get();
        Attempt owner = null;
        if (attempt != null && attempt.player == player && attempt.expectKnockback) {
            attempt.expectKnockback = false;
            owner = attempt;
        }
        KnockbackCall call = new KnockbackCall(KNOCKBACK.get(), owner);
        KNOCKBACK.set(call);
        return call;
    }

    public static void endKnockback(KnockbackCall call) {
        restore(KNOCKBACK, call.previous);
    }

    public static void knockbackWrite(ServerPlayer player, Vec3 before, Vec3 after) {
        if (before.equals(after)) return;
        PlayerRageKnockback.clear(player);
        KnockbackCall call = KNOCKBACK.get();
        if (call != null && call.owner != null && call.owner.player == player && !call.owner.superseded) {
            if (call.owner.cause == 0) call.owner.cause = PlayerRage.nextCauseId();
            PlayerRageKnockback.launch(player, call.owner.cause, before, after);
        }
    }

    /** Ticket 15 may read this during the same native hurt invocation, before death is committed. */
    public static long lethalCause(ServerPlayer player, DamageSource source) {
        Attempt attempt = current(player, source);
        return attempt != null && attempt.lethal ? attempt.cause : 0;
    }

    public static Landing beginLanding(ServerPlayer player, double dx, double dy, double dz, boolean onGround) {
        long cause = PlayerRageKnockback.landingCause(player, dx, dy, dz, onGround);
        Landing landing = new Landing(LANDING.get(), player, cause);
        LANDING.set(landing);
        return landing;
    }

    public static Landing authorizeFallHurt(ServerPlayer player, DamageSource source) {
        Landing landing = LANDING.get();
        if (landing == null || landing.player != player || landing.cause == 0 || landing.claimed
                || landing.source != null || !source.is(DamageTypeTags.IS_FALL)) return null;
        landing.source = source;
        return landing;
    }

    public static void endFallHurt(Landing landing) {
        if (landing != null) landing.source = null;
    }

    public static void endLanding(Landing landing) {
        restore(LANDING, landing.previous);
    }

    private static <T> void restore(ThreadLocal<T> local, T previous) {
        if (previous == null) local.remove();
        else local.set(previous);
    }

    private PlayerRageIncoming() {}
}
