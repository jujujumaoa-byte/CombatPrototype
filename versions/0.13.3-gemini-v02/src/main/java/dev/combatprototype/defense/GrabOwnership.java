package dev.combatprototype.defense;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;

/** One movement owner per live target. Freeze and timed stun use their own independent sources. */
public final class GrabOwnership implements AutoCloseable {
    private static final Map<UUID, GrabOwnership> HELD = new HashMap<>();
    private final LivingEntity target;

    private GrabOwnership(LivingEntity target) { this.target = target; }
    public static GrabOwnership acquire(LivingEntity target) {
        var lease = new GrabOwnership(target);
        return HELD.putIfAbsent(target.getUUID(), lease) == null ? lease : null;
    }
    @Override public void close() { HELD.remove(target.getUUID(), this); }
}
