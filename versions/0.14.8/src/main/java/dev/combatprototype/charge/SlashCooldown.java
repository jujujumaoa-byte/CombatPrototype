package dev.combatprototype.charge;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.network.CombatNetworking;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/** A world-tick deadline in NeoForge's saved player data, independent of all defensive cooldowns. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class SlashCooldown {
    private static final String READY_AT = CombatMod.ID + ":slash_ready_at";

    public static int remaining(ServerPlayer player) {
        var data = data(player, false);
        long now = ParryManager.clock(player);
        long ready = data == null ? 0 : data.getLong(READY_AT);
        return ready <= now ? 0 : (int)Math.min(Integer.MAX_VALUE, ready - now);
    }

    /** Only the accepted slash release path calls this, before any damage callbacks. */
    public static void start(ServerPlayer player) {
        int ticks = CombatConfig.SLASH_COOLDOWN_TICKS.get();
        if (ticks <= 0) return;
        long now = ParryManager.clock(player);
        data(player, true).putLong(READY_AT, now + Math.min(ticks, Long.MAX_VALUE - now));
        CombatNetworking.syncActionLocks(player);
    }

    public static void reset(ServerPlayer player) {
        var saved = data(player, false);
        if (saved != null) saved.remove(READY_AT);
        CombatNetworking.syncActionLocks(player);
    }

    private static CompoundTag data(ServerPlayer player, boolean create) {
        CompoundTag root = player.getPersistentData();
        if (root.get(Player.PERSISTED_NBT_TAG) instanceof CompoundTag data) return data;
        if (!create) return null;
        CompoundTag data = new CompoundTag();
        root.put(Player.PERSISTED_NBT_TAG, data);
        return data;
    }

    @SubscribeEvent
    public static void tick(PlayerTickEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var data = data(player, false);
        if (data != null && data.contains(READY_AT) && data.getLong(READY_AT) <= ParryManager.clock(player)) {
            data.remove(READY_AT);
            CombatNetworking.syncActionLocks(player);
        }
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) CombatNetworking.syncActionLocks(player);
    }
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) CombatNetworking.syncActionLocks(player);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) CombatNetworking.syncActionLocks(player);
    }
    private SlashCooldown() {}
}
