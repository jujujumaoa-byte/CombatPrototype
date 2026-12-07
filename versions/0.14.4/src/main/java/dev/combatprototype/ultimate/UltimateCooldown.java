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

/** Independent saved deadlines use the same NeoForge player persistence and overworld clock as great slash. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class UltimateCooldown {
    public static final int FULL_TICKS = 3600, MISS_TICKS = 300;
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
        return (int)Math.clamp(deadline-tick,0,Integer.MAX_VALUE);
    }
    public static void start(ServerPlayer player, Kind kind) {
        data(player, true).putLong(kind.key, ParryManager.clock(player) + FULL_TICKS);
        sync(player);
    }
    public static void miss(ServerPlayer player) {
        data(player, true).putLong(Kind.BODYSLAM.key, ParryManager.clock(player) + MISS_TICKS);
        sync(player);
    }

    public static void reset(ServerPlayer player) {
        var saved = data(player, false);
        if (saved != null) for (var kind : Kind.values()) saved.remove(kind.key);
        sync(player);
    }
    public static void sync(ServerPlayer player) {
        if (player.connection != null && player.connection.getConnection().channel() != null
                && player.connection.hasChannel(UltimateCooldownPayload.TYPE))
            PacketDistributor.sendToPlayer(player, new UltimateCooldownPayload(player.level().dimension().location(),
                    deadline(player, Kind.DIMENSION_CUT), deadline(player, Kind.BODYSLAM)));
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
