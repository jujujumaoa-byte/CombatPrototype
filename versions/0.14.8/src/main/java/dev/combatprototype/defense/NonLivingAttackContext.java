package dev.combatprototype.defense;

import java.util.ArrayDeque;
import java.util.Deque;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;

/** Attribution for the few vanilla nonliving hurt paths that do not publish LivingDamageEvent. */
public final class NonLivingAttackContext {
    public record Attempt(Entity target, ServerPlayer attacker) {}
    private static final ThreadLocal<Deque<Attempt>> ATTEMPTS = new ThreadLocal<>();

    public static Attempt enter(Entity target, DamageSource source, float amount) {
        Attempt attempt = new Attempt(target, attacker(target, source, amount));
        Deque<Attempt> stack = ATTEMPTS.get();
        if (stack == null) { stack = new ArrayDeque<>(); ATTEMPTS.set(stack); }
        stack.push(attempt);
        return attempt;
    }

    public static void exit(Attempt attempt) {
        Deque<Attempt> stack = ATTEMPTS.get();
        if (stack.peek() == attempt) stack.pop(); else stack.remove(attempt);
        if (stack.isEmpty()) ATTEMPTS.remove();
    }

    /** Called after removalReason was committed but before world removal forgets captured identity. */
    public static void removalCommitted(Entity target, Entity.RemovalReason reason) {
        Deque<Attempt> stack = ATTEMPTS.get();
        Attempt attempt = stack == null ? null : stack.peek();
        if (attempt != null && attempt.target() == target && attempt.attacker() != null
                && target.getRemovalReason() == reason
                && (reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED))
            TimeStopManager.effectiveAttack(attempt.attacker(), target);
    }

    public static void healthChanged(Entity target, DamageSource source, float amount, int before, int after) {
        if (after >= before || amount <= 0) return;
        actualChange(target, source, amount);
    }

    /** Actual item-frame content removal is an effective hit even though the frame survives. */
    public static void actualChange(Entity target, DamageSource source, float amount) {
        ServerPlayer attacker = attacker(target, source, amount);
        if (attacker != null) TimeStopManager.effectiveAttack(attacker, target);
    }

    private static ServerPlayer attacker(Entity target, DamageSource source, float amount) {
        // Zero is meaningful for vanilla BlockAttachedEntity.skipAttackInteraction: it really
        // breaks paintings/empty frames. Zero without a committed change never reaches a hook.
        return !target.level().isClientSide && source != null && Float.isFinite(amount) && amount >= 0
                && source.getEntity() instanceof ServerPlayer player ? player : null;
    }

    private NonLivingAttackContext() {}
}
