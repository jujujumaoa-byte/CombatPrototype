package dev.combatprototype.attack;

import java.util.function.BooleanSupplier;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Permits one native knockback invocation on the intended victim, even inside nested event callbacks. */
public final class FistKnockback {
    private static final ThreadLocal<Attempt> REQUESTED = new ThreadLocal<>();
    private static final ThreadLocal<Attempt> RUNNING = new ThreadLocal<>();
    private static final ThreadLocal<NativeHit> NATIVE_HIT = new ThreadLocal<>();

    public static final class Attempt {
        private final LivingEntity target;
        private boolean entered;
        private boolean horizontalImpulse;

        private Attempt(LivingEntity target) {
            this.target = target;
        }
    }

    /** One Player.attack damage call, for vanilla hurt and sprint knockback. */
    public static final class NativeHit {
        private final LivingEntity target;
        private final DamageSource source;
        private final float health, absorption;
        private int depth;

        public NativeHit(LivingEntity target, DamageSource source) {
            this.target = target;
            this.source = source;
            health = target.getHealth();
            absorption = target.getAbsorptionAmount();
        }

        public boolean damage(BooleanSupplier hurt) {
            var previous = NATIVE_HIT.get();
            NATIVE_HIT.set(this);
            try {
                return hurt.getAsBoolean();
            } finally {
                if (previous == null) NATIVE_HIT.remove();
                else NATIVE_HIT.set(previous);
            }
        }

        public boolean damaged(LivingEntity victim) {
            return target == victim && target.isAlive()
                    && (target.getHealth() < health || target.getAbsorptionAmount() < absorption);
        }
    }

    public static NativeHit enterHurt(LivingEntity target, DamageSource source) {
        var hit = NATIVE_HIT.get();
        if (hit == null || hit.target != target || hit.source != source) return null;
        hit.depth++;
        return hit;
    }

    public static void exitHurt(NativeHit hit) {
        if (hit != null) hit.depth--;
    }

    public static boolean ownsNativeHurtImpulse(LivingEntity target, DamageSource source) {
        var hit = NATIVE_HIT.get();
        return hit != null && hit.source == source && hit.depth == 1 && hit.damaged(target);
    }

    public static boolean apply(LivingEntity target, Runnable nativeCall) {
        var previous = REQUESTED.get();
        var attempt = new Attempt(target);
        REQUESTED.set(attempt);
        try {
            nativeCall.run();
            return attempt.horizontalImpulse;
        } finally {
            restore(REQUESTED, previous);
        }
    }

    public static Attempt enter(LivingEntity target) {
        var previous = RUNNING.get();
        var request = REQUESTED.get();
        if (request != null && request.target == target && !request.entered) {
            request.entered = true;
            RUNNING.set(request);
        } else {
            RUNNING.remove();
        }
        return previous;
    }

    public static void exit(Attempt previous) {
        restore(RUNNING, previous);
    }

    public static boolean ignoresResistance(LivingEntity target) {
        var attempt = RUNNING.get();
        return attempt != null && attempt.target == target;
    }

    public static void recordWrite(LivingEntity target, Vec3 before, Vec3 after) {
        var attempt = RUNNING.get();
        if (attempt == null || attempt.target != target) return;
        double change = after.subtract(before).horizontalDistanceSqr();
        double resultingSpeed = after.horizontalDistanceSqr();
        attempt.horizontalImpulse = Double.isFinite(change) && Double.isFinite(resultingSpeed)
                && change > 1.0E-10 && resultingSpeed > 1.0E-10;
    }

    private static void restore(ThreadLocal<Attempt> slot, Attempt attempt) {
        if (attempt == null) slot.remove();
        else slot.set(attempt);
    }

    private FistKnockback() {}
}
