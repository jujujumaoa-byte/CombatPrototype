package dev.combatprototype.defense;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Associates a guard result with its victim and exact damage source for the caller's post-hurt impulse. */
public final class AxeImpact {
    public static final double BLOCK_HORIZONTAL = 0.15;
    // Neither map value keeps its key alive. Sources held by a delayed caller retain their result.
    private static final Map<ServerPlayer, Map<DamageSource, Double>> HITS = new WeakHashMap<>();
    private static final ThreadLocal<LivingEntity> NEXT_BLOCKED_KNOCKBACK = new ThreadLocal<>();

    public static void begin(ServerPlayer target, DamageSource source) {
        var hits = HITS.get(target);
        if (hits != null) hits.remove(source);
    }

    static void blocked(ServerPlayer target, DamageSource source, boolean perfect) {
        HITS.computeIfAbsent(target, unused -> new WeakHashMap<>()).put(source, perfect ? 0.0 : BLOCK_HORIZONTAL);
    }

    public static double horizontal(Entity target, DamageSource source) {
        if (!(target instanceof ServerPlayer player)) return 1;
        var hits = HITS.get(player);
        return hits == null ? 1 : hits.getOrDefault(source, 1.0);
    }

    public static Vec3 additive(Entity target, DamageSource source, double x, double y, double z) {
        double factor = horizontal(target, source);
        if (factor == 0) return Vec3.ZERO;
        return factor == 1 ? new Vec3(x, y, z) : new Vec3(x * factor, Math.min(0, y), z * factor);
    }

    /** Vanilla still posts its knockback event and applies resistance. Only its own final write is filtered. */
    public static void knockback(LivingEntity target, DamageSource source, Runnable nativeCall) {
        double factor = horizontal(target, source);
        if (factor == 0) return;
        if (factor == 1) {
            nativeCall.run();
            return;
        }
        LivingEntity previous = NEXT_BLOCKED_KNOCKBACK.get();
        NEXT_BLOCKED_KNOCKBACK.set(target);
        try {
            nativeCall.run();
        } finally {
            if (previous == null) NEXT_BLOCKED_KNOCKBACK.remove(); else NEXT_BLOCKED_KNOCKBACK.set(previous);
        }
    }

    /** Claimed once at method entry so nested event listeners retain their own impulse. */
    public static boolean takeBlock(LivingEntity target) {
        if (NEXT_BLOCKED_KNOCKBACK.get() != target) return false;
        NEXT_BLOCKED_KNOCKBACK.remove();
        return true;
    }

    private AxeImpact() {}
}