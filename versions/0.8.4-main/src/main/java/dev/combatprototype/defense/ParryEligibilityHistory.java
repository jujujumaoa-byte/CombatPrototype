package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.latency.EligibilityTimeline;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEquipmentChangeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Historical input eligibility, separately from eligibility at impact and receipt.
 * Native equipment writes, selected-slot packets and container events supplement tick samples.
 * Multiple actual observations fail closed if any one was ineligible in the same tick.
 */
@EventBusSubscriber(modid = CombatMod.ID)
public final class ParryEligibilityHistory {
    private static final Map<UUID, Entry> PLAYERS = new HashMap<>();
    private static int retentionTicks = 100;
    private static final Object TOO_MANY_SOURCES=new Object();

    private static final class Entry {
        final ServerPlayer player;
        final ResourceKey<Level> dimension;
        final EligibilityTimeline timeline;
        final EligibilityTimeline withoutStun;
        final java.util.NavigableMap<Long,java.util.Set<Object>> controls=new java.util.TreeMap<>();
        Entry(ServerPlayer player) {
            this.player = player;
            dimension = player.level().dimension();
            timeline = new EligibilityTimeline(retentionTicks);
            withoutStun = new EligibilityTimeline(retentionTicks);
        }
    }

    private static void configure() {
        int configured = CombatConfig.PARRY_HISTORY_TICKS.get();
        if (configured != retentionTicks) {
            retentionTicks = configured;
            PLAYERS.clear();
        }
    }

    /** Does not manufacture history before this tick, even if this is the first observation. */
    public static void observe(ServerPlayer player) {
        // Inventory writes by another mod off the server thread cannot safely mutate this history.
        if (player.server == null || !player.server.isSameThread()) return;
        configure();
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry == null || entry.player != player || entry.dimension != player.level().dimension()) {
            entry = new Entry(player);
            PLAYERS.put(player.getUUID(), entry);
        }
        long now=ParryManager.clock(player);
        entry.timeline.observe(now,ParryManager.eligibleForParry(player));
        entry.withoutStun.observe(now,ParryManager.eligibleIgnoringStun(player));
        var sources=dev.combatprototype.control.StunManager.controlSources(player);
        var merged=new java.util.HashSet<Object>(entry.controls.getOrDefault(now,java.util.Set.of()));
        merged.addAll(sources);entry.controls.put(now,merged.size()>32?java.util.Set.of(TOO_MANY_SOURCES):java.util.Set.copyOf(merged));
        var anchor=entry.controls.floorEntry(now-retentionTicks);
        entry.controls.headMap(now-retentionTicks,false).clear();
        if(anchor!=null)entry.controls.putIfAbsent(anchor.getKey(),anchor.getValue());
    }

    public static boolean eligibleAt(ServerPlayer player, long tick) {
        configure();
        Entry entry = PLAYERS.get(player.getUUID());
        return entry != null && entry.player == player && entry.dimension == player.level().dimension()
                && entry.timeline.eligibleAt(tick, ParryManager.clock(player));
    }
    public static boolean eligibleForRecovery(ServerPlayer player,long tick,ParryDamageHistory.DamageContext context){
        if(eligibleAt(player,tick))return true;
        Entry entry=PLAYERS.get(player.getUUID());
        var lease=ParryDamageHistory.recoveryLease(player,context);
        if(entry==null||entry.player!=player||lease==null||!entry.withoutStun.eligibleAt(tick,ParryManager.clock(player)))return false;
        var sample=entry.controls.floorEntry(tick);var source=dev.combatprototype.control.StunManager.sourceIdentity(lease);
        return sample!=null&&sample.getValue().stream().allMatch(token->token==source);
    }

    public static void clear(ServerPlayer player) {
        Entry entry = PLAYERS.get(player.getUUID());
        if (entry != null && entry.player == player) PLAYERS.remove(player.getUUID());
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Pre event) {
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) observe(player);
    }
    @SubscribeEvent public static void equipment(LivingEquipmentChangeEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) observe(player);
    }
    @SubscribeEvent public static void container(PlayerContainerEvent event) {
        // Native Open is posted after assignment; Close is posted before reverting to inventoryMenu.
        if (event.getEntity() instanceof ServerPlayer player) observe(player);
    }
    @SubscribeEvent public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }
    @SubscribeEvent public static void teleport(EntityTeleportEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !EvasiveEffects.isInternalMovement(player)) clear(player);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }
    @SubscribeEvent public static void clone(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer player) clear(player);
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { PLAYERS.clear(); }
    private ParryEligibilityHistory() {}
}
