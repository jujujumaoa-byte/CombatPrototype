package dev.combatprototype.defense;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import dev.combatprototype.mixin.ExplosionSourceAccess;
import dev.combatprototype.config.CombatConfig;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.level.Explosion;

/** Scope is the exact nested hurt invocation, not a tick-wide grant of knockback immunity. */
public final class ParryImpactGuard {
    public static final class Attempt {
        private final LivingEntity target;
        private final DamageSource source;
        private boolean parried, suppressImpulse, incomingObserved;
        private Attempt(LivingEntity target, DamageSource source) { this.target = target; this.source = source; }
        public boolean parried() { return parried; }
    }
    /** One arrow hit, retained beyond hurt's return only for that caller's fire rollback. */
    public static final class ArrowAttempt {
        private final AbstractArrow arrow;
        private final Entity target;
        private boolean parried, suppressImpulse;
        private ArrowAttempt(AbstractArrow arrow, Entity target) { this.arrow = arrow; this.target = target; }
    }
    private record ExplosionBlock(LivingEntity target, Explosion explosion, long tick) {}
    private static final ThreadLocal<Deque<Attempt>> ATTEMPTS = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<Explosion>> CURRENT_EXPLOSIONS = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<ArrowAttempt>> ARROW_HITS = ThreadLocal.withInitial(ArrayDeque::new);
    private static final Map<UUID, ExplosionBlock> EXPLOSIONS = new HashMap<>();
    private record RejectedImpulse(ServerPlayer target, DamageSource source, long expires) {}
    private static final Map<UUID, Deque<RejectedImpulse>> REJECTED = new HashMap<>();

    /** Reusing the source for an actual new hurt starts a new invocation. Untagged movement never consults this table. */
    public static Attempt enter(LivingEntity target, DamageSource source) {
        if (target instanceof ServerPlayer player) {
            AxeImpact.begin(player, source);
            var queue = REJECTED.get(player.getUUID());
            if (queue != null) queue.removeIf(hit -> hit.source == source);
        }
        Attempt attempt = new Attempt(target, source); ATTEMPTS.get().push(attempt); return attempt;
    }
    public static void exit(Attempt attempt) {
        Deque<Attempt> stack = ATTEMPTS.get();
        if (stack.peek() == attempt) stack.pop(); else stack.remove(attempt);
        if (stack.isEmpty()) ATTEMPTS.remove();
    }
    static boolean claimIncoming(LivingEntity target, DamageSource source) {
        Attempt current = ATTEMPTS.get().peek();
        if (current == null || current.target != target || current.source != source || current.incomingObserved) return false;
        current.incomingObserved = true;
        return true;
    }
    public static void mark(LivingEntity target, DamageSource source, long now) {
        markImpact(target, source, now, true);
        if (target instanceof ServerPlayer player) rememberRejectedImpulse(player, source, now);
    }

    public static void markGuardImpact(LivingEntity target, DamageSource source, long now) {
        markImpact(target, source, now, false);
    }

    private static void markImpact(LivingEntity target, DamageSource source, long now, boolean parried) {
        Attempt current = ATTEMPTS.get().peek();
        if (current != null && current.target == target && current.source == source) {
            current.parried |= parried;
            current.suppressImpulse = true;
        }
        ArrowAttempt arrow = ARROW_HITS.get().peek();
        if (arrow != null && arrow.target == target && source.getDirectEntity() == arrow.arrow) {
            arrow.parried |= parried;
            arrow.suppressImpulse = true;
        }
        Explosion explosion = CURRENT_EXPLOSIONS.get().peek();
        if (explosion != null && ((ExplosionSourceAccess) explosion).combatprototype$damageSource() == source)
            EXPLOSIONS.put(target.getUUID(), new ExplosionBlock(target, explosion, now));
    }
    static void rememberRejectedImpulse(ServerPlayer player, DamageSource source, long now) {
        // Environmental DamageSources may be shared by unrelated hits. Only keep attributable attacks.
        if (source == null || source.getEntity() == null && source.getDirectEntity() == null) return;
        var queue = REJECTED.computeIfAbsent(player.getUUID(), ignored -> new ArrayDeque<>());
        queue.removeIf(hit -> hit.target != player || hit.source == source);
        while (queue.size() >= CombatConfig.PARRY_HISTORY_CAPACITY.get()) queue.removeFirst();
        queue.addLast(new RejectedImpulse(player, source, now + CombatConfig.PARRY_HISTORY_TICKS.get()));
    }

    static boolean rejectedImpulse(ServerPlayer player, DamageSource source) {
        var queue = REJECTED.get(player.getUUID());
        if (queue == null || source == null) return false;
        long now = ParryManager.clock(player);
        for (var hit : queue) if (hit.target == player && hit.source == source && now < hit.expires) return true;
        return false;
    }

    public static boolean isParried(LivingEntity target, DamageSource source) {
        Attempt current = ATTEMPTS.get().peek();
        return current != null && current.target == target && current.source == source && current.parried;
    }
    public static boolean suppressKnockback(LivingEntity target) {
        Attempt current = ATTEMPTS.get().peek();
        return current != null && current.target == target && current.suppressImpulse;
    }

    public static boolean suppressArrowImpulse(AbstractArrow arrow, LivingEntity target) {
        ArrowAttempt attempt = ARROW_HITS.get().peek();
        return attempt != null && attempt.arrow == arrow && attempt.target == target && attempt.suppressImpulse;
    }

    public static ArrowAttempt enterArrow(AbstractArrow arrow, Entity target) {
        ArrowAttempt attempt = new ArrowAttempt(arrow, target);
        ARROW_HITS.get().push(attempt);
        return attempt;
    }
    public static void exitArrow(ArrowAttempt attempt) {
        Deque<ArrowAttempt> stack = ARROW_HITS.get();
        if (stack.peek() == attempt) stack.pop(); else stack.remove(attempt);
        if (stack.isEmpty()) ARROW_HITS.remove();
    }
    public static boolean suppressArrowFireRestore(AbstractArrow arrow, Entity target) {
        ArrowAttempt attempt = ARROW_HITS.get().peek();
        return attempt != null && attempt.arrow == arrow && attempt.target == target && attempt.parried;
    }
    public static Explosion currentExplosion() { return CURRENT_EXPLOSIONS.get().peek(); }
    public static void enterExplosion(Explosion explosion) { CURRENT_EXPLOSIONS.get().push(explosion); }
    public static void exitExplosion(Explosion explosion) {
        Deque<Explosion> stack = CURRENT_EXPLOSIONS.get();
        if (stack.peek() == explosion) stack.pop(); else stack.remove(explosion);
        if (stack.isEmpty()) CURRENT_EXPLOSIONS.remove();
    }
    public static boolean suppressExplosion(LivingEntity target, Explosion explosion, long now) {
        ExplosionBlock blocked = EXPLOSIONS.get(target.getUUID());
        if (blocked == null || blocked.target != target || blocked.explosion != explosion || blocked.tick != now) return false;
        EXPLOSIONS.remove(target.getUUID());
        return true;
    }
    public static void cleanup(long now) {
        EXPLOSIONS.values().removeIf(blocked -> blocked.tick != now);
        REJECTED.values().removeIf(queue -> {
            while (!queue.isEmpty() && queue.getFirst().expires <= now) queue.removeFirst();
            return queue.isEmpty();
        });
    }
    public static void clear(LivingEntity target) { EXPLOSIONS.remove(target.getUUID()); REJECTED.remove(target.getUUID()); }
    public static void clearAll() { REJECTED.clear(); EXPLOSIONS.clear(); ATTEMPTS.remove(); CURRENT_EXPLOSIONS.remove(); ARROW_HITS.remove(); }
    private ParryImpactGuard() {}
}
