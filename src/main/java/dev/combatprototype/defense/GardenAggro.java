package dev.combatprototype.defense;

import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.monster.warden.Warden;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent.LivingTargetType;

/** Temporary attack target for this duel, using the mob's own goals or registered Brain memories. */
final class GardenAggro {
    final Mob mob;
    final Warden opponent;
    private final Brain<?> brain;
    private final boolean usesBrain;
    private final LivingEntity previousTarget;
    private final long previousTargetExpiry;
    private final boolean usesAngerMemory;
    private final UUID previousAnger;
    private final long previousAngerExpiry;
    private final long start;
    private boolean closed;

    static GardenAggro create(LivingEntity target, Warden opponent, long now) {
        return target instanceof Mob mob && valid(mob, opponent) ? new GardenAggro(mob, opponent, now) : null;
    }

    private GardenAggro(Mob mob, Warden opponent, long now) {
        this.mob = mob;
        this.opponent = opponent;
        start = now;
        brain = mob.getBrain();
        usesBrain = registered(MemoryModuleType.ATTACK_TARGET);
        previousTarget = target();
        previousTargetExpiry = usesBrain ? brain.getTimeUntilExpiry(MemoryModuleType.ATTACK_TARGET) : Long.MAX_VALUE;
        usesAngerMemory = usesBrain && registered(MemoryModuleType.ANGRY_AT);
        previousAnger = usesAngerMemory ? brain.getMemory(MemoryModuleType.ANGRY_AT).orElse(null) : null;
        previousAngerExpiry = usesAngerMemory ? brain.getTimeUntilExpiry(MemoryModuleType.ANGRY_AT) : 0;
    }

    boolean active() { return !closed && valid(mob, opponent); }

    void maintain(long remaining) {
        if (!active()) return;
        // Leave cleanup to the domain, including when the Brain ticks before the final server tick callback.
        long memoryTicks = remaining + 1;
        if (target() != opponent) {
            if (usesBrain) {
                var change = CommonHooks.onLivingChangeTarget(mob, opponent, LivingTargetType.BEHAVIOR_TARGET);
                if (!active() || change.isCanceled() || change.getNewAboutToBeSetTarget() != opponent) return;
                brain.setMemoryWithExpiry(MemoryModuleType.ATTACK_TARGET, opponent, memoryTicks);
                brain.eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);
                brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            } else {
                mob.setTarget(opponent);
                if (!active() || target() != opponent) return;
            }
            mob.getNavigation().stop();
        }
        if (usesAngerMemory && !brain.isMemoryValue(MemoryModuleType.ANGRY_AT, opponent.getUUID()))
            brain.setMemoryWithExpiry(MemoryModuleType.ANGRY_AT, opponent.getUUID(), memoryTicks);
    }

    void close(long now) {
        if (closed) return;
        closed = true;
        if (target() == opponent) {
            var restore = previousTarget != opponent && valid(mob, previousTarget) && !Pacification.preventsTarget(mob, previousTarget)
                    ? previousTarget : null;
            if (usesBrain) restore(MemoryModuleType.ATTACK_TARGET, restore, previousTargetExpiry, now);
            else mob.setTarget(restore);
            mob.getNavigation().stop();
        }
        if (usesAngerMemory && brain.isMemoryValue(MemoryModuleType.ANGRY_AT, opponent.getUUID())) {
            UUID restore = opponent.getUUID().equals(previousAnger) ? null : previousAnger;
            restore(MemoryModuleType.ANGRY_AT, restore, previousAngerExpiry, now);
        }
    }

    private boolean registered(MemoryModuleType<?> memory) { return brain.checkMemory(memory, MemoryStatus.REGISTERED); }

    private LivingEntity target() {
        return usesBrain ? brain.getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null) : mob.getTarget();
    }

    private <T> void restore(MemoryModuleType<T> key, T value, long expiry, long now) {
        if (value == null || expiry <= now - start) brain.eraseMemory(key);
        else if (expiry == Long.MAX_VALUE) brain.setMemory(key, value);
        else brain.setMemoryWithExpiry(key, value, expiry - (now - start));
    }

    private static boolean valid(Mob mob, LivingEntity target) {
        return mob.isAlive() && !mob.isRemoved() && target != null && target != mob && target.isAlive() && !target.isRemoved()
                && target.level() == mob.level() && mob.canAttackType(target.getType()) && mob.canAttack(target) && !mob.isAlliedTo(target);
    }
}
