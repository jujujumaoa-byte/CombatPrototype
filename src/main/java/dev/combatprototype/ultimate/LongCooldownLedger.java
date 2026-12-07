package dev.combatprototype.ultimate;

import dev.combatprototype.CombatMod;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** World-saved UUID ledger. Overworld game time advances with the server and is saved with the world. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class LongCooldownLedger extends SavedData {
    public static final int VOID_TICKS = 900;
    public static final int GARDEN_TICKS = 1500;
    public static final int ULTIMATE_TICKS = 1800;

    public enum Kind {
        VOID("Void", VOID_TICKS), GARDEN("Garden", GARDEN_TICKS), ULTIMATE("Ultimate", ULTIMATE_TICKS);

        private final String key;
        private final int ticks;

        Kind(String key, int ticks) {
            this.key = key;
            this.ticks = ticks;
        }
    }

    private static final String DATA_FILE = "combatprototype_long_cooldowns_v1";
    private static final Factory<LongCooldownLedger> FACTORY =
            new Factory<>(LongCooldownLedger::new, (tag, provider) -> new LongCooldownLedger(tag));

    private final Map<UUID, EnumMap<Kind, Long>> deadlines = new HashMap<>();

    LongCooldownLedger() {}

    LongCooldownLedger(CompoundTag tag) {
        var players = tag.getCompound("Players");
        for (String key : players.getAllKeys()) {
            UUID player;
            try {
                player = UUID.fromString(key);
            } catch (IllegalArgumentException malformedUuid) {
                continue;
            }
            var row = players.getCompound(key);
            var values = new EnumMap<Kind, Long>(Kind.class);
            for (var kind : Kind.values()) {
                long deadline = row.getLong(kind.key);
                if (deadline > 0) values.put(kind, deadline);
            }
            if (!values.isEmpty()) deadlines.put(player, values);
        }
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        var players = new CompoundTag();
        for (var entry : deadlines.entrySet()) {
            var row = new CompoundTag();
            entry.getValue().forEach((kind, deadline) -> row.putLong(kind.key, deadline));
            players.put(entry.getKey().toString(), row);
        }
        tag.put("Players", players);
        return tag;
    }

    static LongCooldownLedger get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_FILE);
    }

    public static int remaining(ServerPlayer player, Kind kind) {
        return get(player.server).remaining(player.getUUID(), kind, player.server.overworld().getGameTime());
    }

    public static long storedDeadline(ServerPlayer player, Kind kind) {
        var ledger = player.server.overworld().getDataStorage().get(FACTORY, DATA_FILE);
        return ledger == null ? 0 : ledger.deadline(player.getUUID(), kind);
    }

    public static void start(ServerPlayer player, Kind kind) {
        get(player.server).start(player.getUUID(), kind, player.server.overworld().getGameTime());
    }

    public static void clear(ServerPlayer player, Kind kind) {
        get(player.server).clear(player.getUUID(), kind);
    }

    long deadline(UUID player, Kind kind) {
        var row = deadlines.get(player);
        return row == null ? 0 : row.getOrDefault(kind, 0L);
    }

    int remaining(UUID player, Kind kind, long now) {
        return remainingAt(deadline(player, kind), now);
    }

    static int remainingAt(long deadline, long now) {
        return deadline <= now ? 0 : (int) Math.min(Integer.MAX_VALUE, deadline - now);
    }

    void start(UUID player, Kind kind, long now) {
        recordUntil(player, kind, now + Math.min(kind.ticks, Long.MAX_VALUE - now));
    }

    long carryLegacyUltimate(UUID player, long now, long dimensionCut, long bodyslam) {
        long legacyDeadline = Math.max(dimensionCut, bodyslam);
        if (legacyDeadline > now) recordUntil(player, Kind.ULTIMATE, legacyDeadline);
        return deadline(player, Kind.ULTIMATE);
    }

    private void recordUntil(UUID player, Kind kind, long deadline) {
        if (deadline <= deadline(player, kind)) return;
        deadlines.computeIfAbsent(player, ignored -> new EnumMap<>(Kind.class)).put(kind, deadline);
        setDirty();
    }

    void clear(UUID player, Kind kind) {
        var row = deadlines.get(player);
        if (row == null || row.remove(kind) == null) return;
        if (row.isEmpty()) deadlines.remove(player);
        setDirty();
    }

    void prune(long now) {
        var players = deadlines.values().iterator();
        while (players.hasNext()) {
            var row = players.next();
            if (row.values().removeIf(deadline -> deadline <= now)) setDirty();
            if (row.isEmpty()) players.remove();
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        var overworld = event.getServer().overworld();
        long now = overworld.getGameTime();
        if (now % 1200 != 0) return;
        var ledger = overworld.getDataStorage().get(FACTORY, DATA_FILE);
        if (ledger != null) ledger.prune(now);
    }
}
