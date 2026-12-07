package dev.combatprototype.defense;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;

/** One movement owner per live target. Freeze and timed stun use their own independent sources. */
public final class GrabOwnership implements AutoCloseable {
    private static final Map<UUID, GrabOwnership> HELD = new HashMap<>();
    private final LivingEntity target;
    private Boolean previousNoGravity;

    private GrabOwnership(LivingEntity target) { this.target = target; }
    public static GrabOwnership acquire(LivingEntity target) {
        var lease = new GrabOwnership(target);
        return HELD.putIfAbsent(target.getUUID(), lease) == null ? lease : null;
    }

    static boolean holds(LivingEntity target) {
        var ownership = HELD.get(target.getUUID());
        return ownership != null && ownership.target == target;
    }
    /** Only the finalized Susanoo hold uses this. Other grabs keep their own gravity rules. */
    void suspendGravity() {
        if (HELD.get(target.getUUID()) != this || previousNoGravity != null) return;
        previousNoGravity = target.isNoGravity();
        target.setNoGravity(true);
        stopFall();
    }

    void stopFall() {
        var motion = target.getDeltaMovement();
        if (motion.y != 0) {
            target.setDeltaMovement(motion.x, 0, motion.z);
            target.hurtMarked = true;
        }
        target.resetFallDistance();
    }

    public static boolean savedNoGravity(net.minecraft.world.entity.Entity entity, boolean actual) {
        if (entity.level().isClientSide) return actual;
        var lease = HELD.get(entity.getUUID());
        return lease != null && lease.target == entity && lease.previousNoGravity != null ? lease.previousNoGravity : actual;
    }

    @Override public void close() {
        if (HELD.get(target.getUUID()) != this) return;
        try {
            if (previousNoGravity != null) target.setNoGravity(previousNoGravity);
        } finally {
            HELD.remove(target.getUUID(), this);
        }
    }
}
