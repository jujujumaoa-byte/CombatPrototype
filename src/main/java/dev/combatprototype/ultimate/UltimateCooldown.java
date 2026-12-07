package dev.combatprototype.ultimate;

import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.network.UltimateCooldownPayload;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** The two R1 ultimates use the same saved deadline. Legacy executors retain their original deadlines. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class UltimateCooldown {
    public static final int FULL_TICKS = LongCooldownLedger.ULTIMATE_TICKS, MISS_TICKS = 300;
    private static final int LEGACY_FULL_TICKS = 3600;
    public enum Kind {
        DIMENSION_CUT("dimension_cut"), BODYSLAM("bodyslam");
        final String key;
        Kind(String name) { key = CombatMod.ID + ":" + name + "_ready_at"; }
    }

    private static CompoundTag data(ServerPlayer player, boolean create) {
        CompoundTag root = player.getPersistentData();
        if (root.get(Player.PERSISTED_NBT_TAG) instanceof CompoundTag stored) return stored;
        if (!create) return null;
        CompoundTag stored = new CompoundTag();
        root.put(Player.PERSISTED_NBT_TAG, stored);
        return stored;
    }
    public static long deadline(ServerPlayer player, Kind kind) {
        var saved = data(player, false);
        return saved == null ? 0 : saved.getLong(kind.key);
    }
    public static int remaining(ServerPlayer player, Kind kind) {
        return remainingAt(deadline(player,kind),ParryManager.clock(player));
    }
    public static int remainingAt(long deadline,long tick) {
        return LongCooldownLedger.remainingAt(deadline, tick);
    }
    public static void start(ServerPlayer player, Kind kind) {
        data(player, true).putLong(kind.key, ParryManager.clock(player) + LEGACY_FULL_TICKS);
        sync(player);
    }
    public static void miss(ServerPlayer player) {
        data(player, true).putLong(Kind.BODYSLAM.key, ParryManager.clock(player) + MISS_TICKS);
        sync(player);
    }

    public static int remainingShared(ServerPlayer player) {
        long now = ParryManager.clock(player);
        return remainingAt(sharedDeadline(player, now), now);
    }

    private static long sharedDeadline(ServerPlayer player, long now) {
        return LongCooldownLedger.get(player.server).carryLegacyUltimate(player.getUUID(), now,
                deadline(player, Kind.DIMENSION_CUT), deadline(player, Kind.BODYSLAM));
    }

    /** Called by the committed executor when its effect ownership ends. */
    public static void startShared(ServerPlayer player) {
        var ledger = LongCooldownLedger.get(player.server);
        long now = ParryManager.clock(player);
        ledger.start(player.getUUID(), LongCooldownLedger.Kind.ULTIMATE, now);
        long deadline = ledger.deadline(player.getUUID(), LongCooldownLedger.Kind.ULTIMATE);
        var saved = data(player, true);
        // Keep a projection old builds can read if the world is rolled back to its previous pair of JARs.
        for (Kind kind : Kind.values()) saved.putLong(kind.key, Math.max(deadline, saved.getLong(kind.key)));
        sync(player);
    }

    public static void reset(ServerPlayer player) {
        LongCooldownLedger.clear(player, LongCooldownLedger.Kind.ULTIMATE);
        var saved = data(player, false);
        if (saved != null) for (var kind : Kind.values()) saved.remove(kind.key);
        sync(player);
    }
    public static void sync(ServerPlayer player) {
        if (player.connection != null && player.connection.getConnection().channel() != null
                && player.connection.hasChannel(UltimateCooldownPayload.TYPE)) {
            long shared = sharedDeadline(player, ParryManager.clock(player));
            PacketDistributor.sendToPlayer(player, new UltimateCooldownPayload(player.level().dimension().location(),
                    shared, shared));
        }
    }
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) sync(player);
    }
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) sync(player);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) sync(player);
    }
    private UltimateCooldown() {}
}
