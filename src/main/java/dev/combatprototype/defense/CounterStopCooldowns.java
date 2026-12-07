package dev.combatprototype.defense;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** Durable duel clocks by player UUID, including penalties that become due while a player is offline. */
final class CounterStopCooldowns extends SavedData {
    private static final Factory<CounterStopCooldowns> FACTORY =
            new Factory<>(CounterStopCooldowns::new, (tag, provider) -> new CounterStopCooldowns(tag));
    // Nonnegative values are world-tick deadlines; negative values encode held remaining ticks.
    private final Map<UUID, Long> independent = new HashMap<>();
    private final Map<UUID, Long> ordinaryPenalty = new HashMap<>();
    private boolean initialized;

    private CounterStopCooldowns() {}
    private CounterStopCooldowns(CompoundTag tag) {
        read(tag.getCompound("Independent"), independent);
        read(tag.getCompound("OrdinaryPenalty"), ordinaryPenalty);
    }

    static CounterStopCooldowns get(MinecraftServer server) {
        CounterStopCooldowns value = server.overworld().getDataStorage().computeIfAbsent(FACTORY, "combatprototype_counter_time_stop");
        if (!value.initialized) {
            value.initialized = true;  // A world loaded from disk has no live time-stop leases.
            value.resumeFromDisk(value.independent, server.overworld().getGameTime());
            value.resumeFromDisk(value.ordinaryPenalty, server.overworld().getGameTime());
        }
        return value;
    }

    private void resumeFromDisk(Map<UUID, Long> values, long now) {
        for (var entry : values.entrySet()) if (entry.getValue() < 0) {
            entry.setValue(now - entry.getValue());
            setDirty();
        }
    }

    private static void read(CompoundTag tag, Map<UUID, Long> destination) {
        for (String key : tag.getAllKeys()) {
            try {
                long ticks = tag.getLong(key);
                if (ticks != 0 && ticks >= -Integer.MAX_VALUE) destination.put(UUID.fromString(key), ticks);
            } catch (IllegalArgumentException ignored) { /* Ignore malformed UUID keys in external save edits. */ }
        }
    }

    private static CompoundTag write(Map<UUID, Long> values) {
        CompoundTag tag = new CompoundTag();
        values.forEach((player, time) -> tag.putLong(player.toString(), time));
        return tag;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.put("Independent", write(independent));
        tag.put("OrdinaryPenalty", write(ordinaryPenalty));
        return tag;
    }

    private static int remaining(Map<UUID, Long> values, UUID id, long now) {
        long value = values.getOrDefault(id, 0L);
        return (int) Math.clamp(value < 0 ? -value : value - now, 0, Integer.MAX_VALUE);
    }
    int independent(UUID id, long now) { return remaining(independent, id, now); }
    int ordinary(UUID id, long now) { return remaining(ordinaryPenalty, id, now); }
    long ordinaryReadyFrom(UUID id) { return Math.max(0, ordinaryPenalty.getOrDefault(id, 0L)); }

    void startIndependent(UUID id, int ticks) {
        independent.put(id, -(long) ticks); // Begins during the replacement stop, held at the full value.
        setDirty();
    }
    void startPenalty(UUID id, long now, int ticks, boolean paused) {
        ordinaryPenalty.put(id, paused ? -(long) ticks : now + ticks);
        setDirty();
    }
    boolean clearOrdinary(UUID id, long now) {
        if (ordinary(id, now) == 0) return false;
        // Keep the cutoff for measured historical right presses received after the perfect dodge.
        ordinaryPenalty.put(id, now);
        setDirty();
        return true;
    }

    void clearIndependent(UUID id) {
        if (independent.remove(id) != null) setDirty();
    }
    void pause(UUID id, long now, boolean paused) {
        pause(independent, id, now, paused);
        pause(ordinaryPenalty, id, now, paused);
    }
    private void pause(Map<UUID, Long> values, UUID id, long now, boolean paused) {
        long value = values.getOrDefault(id, 0L);
        if (paused && value > now) {
            values.put(id, now - value); setDirty();
        } else if (!paused && value < 0) {
            values.put(id, now - value); setDirty();
        }
    }
    void prune(long now, int historyTicks) {
        if (ordinaryPenalty.values().removeIf(value -> value >= 0 && value <= now - historyTicks)
                | independent.values().removeIf(value -> value > 0 && value <= now)) setDirty();
    }
}
