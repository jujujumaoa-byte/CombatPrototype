package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.SpareRecords;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.monster.warden.Warden;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** An AI relationship for one mob and one caster. Natural target selection continues for everyone else. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class Pacification {
    private static final int DURATION_TICKS = 12000;
    private static final String KEY = "combatprototype:pacified_by";
    private static final Set<Mob> TRACKED = new HashSet<>();

    public static boolean apply(ServerPlayer caster, SpareRecords.Record record) {
        if (!SpareRecords.consume(caster, record)) return false;
        if (record.target() instanceof Mob mob) {
            var tags = mob.getPersistentData().getCompound(KEY);
            tags.putLong(caster.getStringUUID(), ParryManager.clock(caster) + DURATION_TICKS);
            mob.getPersistentData().put(KEY, tags);
            TRACKED.add(mob);
            forget(mob, caster);
        }
        return true;
    }

    public static boolean preventsTarget(Entity source, Entity target) {
        return source instanceof Mob mob && target instanceof ServerPlayer player && mob.level() == player.level()
                && !mob.level().isClientSide && mob.getPersistentData().getCompound(KEY).getLong(player.getStringUUID()) > ParryManager.clock(player);
    }

    private static <T> void forgetMemory(Mob mob, MemoryModuleType<T> type, T unwanted) {
        var brain = mob.getBrain();
        if (brain.checkMemory(type, MemoryStatus.REGISTERED) && brain.getMemory(type).filter(unwanted::equals).isPresent())
            brain.eraseMemory(type);
    }

    private static void forget(Mob mob, ServerPlayer caster) {
        if (mob.getTarget() == caster) mob.setTarget(null);
        if (mob.getLastHurtByMob() == caster) mob.setLastHurtByMob(null);
        if (mob instanceof Warden warden) warden.clearAnger(caster);
        if (mob instanceof NeutralMob neutral && caster.getUUID().equals(neutral.getPersistentAngerTarget())) {
            neutral.setPersistentAngerTarget(null);
            neutral.setRemainingPersistentAngerTime(0);
        }
        forgetMemory(mob, MemoryModuleType.ATTACK_TARGET, caster);
        forgetMemory(mob, MemoryModuleType.ROAR_TARGET, caster);
        forgetMemory(mob, MemoryModuleType.HURT_BY_ENTITY, caster);
        forgetMemory(mob, MemoryModuleType.ANGRY_AT, caster.getUUID());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void target(LivingChangeTargetEvent event) {
        if (preventsTarget(event.getEntity(), event.getNewAboutToBeSetTarget())) event.setCanceled(true);
    }

    @SubscribeEvent public static void join(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide && event.getEntity() instanceof Mob mob && mob.getPersistentData().contains(KEY))
            TRACKED.add(mob);
    }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) {
        if (!event.getLevel().isClientSide && event.getEntity() instanceof Mob mob) TRACKED.remove(mob);
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        for (var mob : new ArrayList<>(TRACKED)) {
            if (!mob.isAlive() || mob.isRemoved() || !(mob.level() instanceof ServerLevel level)) {
                TRACKED.remove(mob);
                continue;
            }
            CompoundTag tags = mob.getPersistentData().getCompound(KEY);
            for (var key : Set.copyOf(tags.getAllKeys())) {
                if (tags.getLong(key) <= now) tags.remove(key);
            }
            if (tags.isEmpty()) {
                mob.getPersistentData().remove(KEY);
                TRACKED.remove(mob);
                continue;
            }
            for (ServerPlayer player : level.players()) if (tags.getLong(player.getStringUUID()) > now) forget(mob, player);
        }
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { TRACKED.clear(); }
    private Pacification() {}
}
