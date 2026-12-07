package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.latency.InputClock;
import dev.combatprototype.network.ParryClockProbePayload;
import dev.combatprototype.network.ParryClockReplyPayload;
import java.util.HashMap;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Server-thread clock handshake. No estimate is ever manufactured from a ping in milliseconds. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class ParryClockSync {
    public static final int PROBE_INTERVAL_TICKS = 1;
    public static final int MAX_ROUND_TRIP_TICKS = 100;
    private static final Map<UUID, Entry> PLAYERS = new HashMap<>();

    private static final class Entry {
        final ServerPlayer player;
        final ResourceKey<Level> dimension;
        final InputClock clock;
        long lastProbeTick = -1;
        Entry(ServerPlayer player, long epoch) {
            this.player = player;
            this.dimension = player.level().dimension();
            this.clock = new InputClock(epoch);
        }
    }

    private static long nextEpoch(long previous) {
        long value;
        do { value = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE); } while (value == previous);
        return value;
    }

    private static Entry current(ServerPlayer player) {
        Entry entry = PLAYERS.get(player.getUUID());
        return entry != null && entry.player == player && entry.dimension == player.level().dimension() ? entry : null;
    }

    private static Entry ensure(ServerPlayer player) {
        Entry entry = current(player);
        if (entry == null) {
            Entry old = PLAYERS.get(player.getUUID());
            entry = new Entry(player, nextEpoch(old == null ? 0 : old.clock.epoch()));
            PLAYERS.put(player.getUUID(), entry);
        }
        return entry;
    }

    public static long epoch(ServerPlayer player) { return ensure(player).clock.epoch(); }
    public static boolean ready(ServerPlayer player) {
        Entry entry = current(player);
        return entry != null && entry.clock.ready();
    }

    /**
     * Generates AND sends this exact request. Tests can answer the returned nonce
     * through reply(), exercising the same acceptance path as the network handler.
     */
    public static ParryClockProbePayload probe(ServerPlayer player) {
        ParryEligibilityHistory.observe(player);
        Entry entry = ensure(player);
        long now = ParryManager.clock(player);
        if (now < entry.lastProbeTick) {
            entry = new Entry(player, nextEpoch(entry.clock.epoch()));
            PLAYERS.put(player.getUUID(), entry);
        }
        long nonce = entry.clock.issueProbe(now);
        entry.lastProbeTick = now;
        ParryClockProbePayload payload = new ParryClockProbePayload(entry.clock.epoch(), nonce, now, entry.dimension.location());
        if (player.connection != null) PacketDistributor.sendToPlayer(player, payload);
        return payload;
    }

    /** Invalidates every pending nonce and historical mapping before notifying the client. */
    public static ParryClockProbePayload reset(ServerPlayer player) {
        Entry old = PLAYERS.get(player.getUUID());
        PLAYERS.put(player.getUUID(), new Entry(player, nextEpoch(old == null ? 0 : old.clock.epoch())));
        return probe(player);
    }

    public static boolean reply(ServerPlayer player, ParryClockReplyPayload payload) {
        Entry entry = current(player);
        return entry != null && entry.clock.acceptEchoReply(payload.epoch(), payload.nonce(), payload.echoedServerTick(),
                ParryManager.clock(player), MAX_ROUND_TRIP_TICKS);
    }

    /** Empty means no valid estimate; callers must distinguish !ready from a rejected timestamp. */
    public static OptionalLong map(ServerPlayer player, long epoch, long clientTick, long now, long maxLate, long futureTolerance) {
        Entry entry = current(player);
        return entry == null ? OptionalLong.empty() : entry.clock.map(epoch, clientTick, now, maxLate, futureTolerance);
    }

    /** Double taps may use measured input ticks, with receipt ticks until this connection is measured. */
    public static OptionalLong doubleTapTick(ServerPlayer player, long epoch, long clientTick, long now) {
        if (!ready(player)) return OptionalLong.of(now);
        return map(player, epoch, clientTick, now, CombatConfig.PARRY_MAX_LATE_TICKS.get(),
                CombatConfig.PARRY_FUTURE_TOLERANCE.get());
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) reset(player);
    }
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) reset(player);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) reset(player);
    }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void death(LivingDeathEvent event) {
        if (!event.isCanceled() && event.getEntity() instanceof ServerPlayer player) reset(player);
    }
    @SubscribeEvent public static void clone(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer player) clear(player);
        // PlayerRespawnEvent follows installation of the replacement player/connection.
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            if (!player.isAlive() || player.isRemoved()) continue;
            Entry entry = current(player);
            if (entry == null || entry.lastProbeTick < 0 || now < entry.lastProbeTick
                    || now - entry.lastProbeTick >= PROBE_INTERVAL_TICKS) probe(player);
        }
    }
    public static void clear(ServerPlayer player) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry != null && entry.player == player) PLAYERS.remove(player.getUUID());
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { PLAYERS.clear(); }
    private ParryClockSync() {}
}
