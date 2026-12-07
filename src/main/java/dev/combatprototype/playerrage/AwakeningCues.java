package dev.combatprototype.playerrage;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.network.AwakeningPresentationPayload;
import dev.combatprototype.network.CombatPresentation;
import dev.combatprototype.rating.RatingPresentation;
import dev.combatprototype.rating.ServerRating;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static dev.combatprototype.network.AwakeningPresentationPayload.*;

@EventBusSubscriber(modid = CombatMod.ID)
public final class AwakeningCues {
    private static final int LONG_FIGHT_TICKS = 30 * 20;
    private static final Map<ServerPlayer, CombatWindow> COMBAT = new WeakHashMap<>();
    private static final Map<ServerPlayer, AwakeningPresentationPayload> STARTED = new WeakHashMap<>();

    private record CombatWindow(long since, long until) {}

    static void combatObserved(ServerPlayer player, long now, long until) {
        try {
            COMBAT.compute(player, (owner, old) -> new CombatWindow(old != null && old.until() > now ? old.since() : now, until));
        } catch (RuntimeException failure) {
            log(player, failure);
        }
    }

    static void started(ServerPlayer player, long generation, PlayerRageLedger.Candidate candidate, long now) {
        try {
            var combat = COMBAT.get(player);
            long duration = combat == null || combat.until() <= now ? 0 : now - combat.since();
            sendStart(player, generation, START, situation(candidate, duration, player.getHealth(), player.getMaxHealth()));
        } catch (RuntimeException failure) {
            log(player, failure);
        }
    }

    static byte situation(PlayerRageLedger.Candidate candidate, long combatTicks, float health, float maxHealth) {
        boolean longFight = combatTicks >= LONG_FIGHT_TICKS;
        if (candidate.d1()) {
            if (candidate.d3() && longFight && health > 0 && health <= maxHealth * 0.1F) return RARE_NEAR_DEATH;
            return NEAR_DEATH;
        }
        return longFight ? LONG_FIGHT : SETBACKS;
    }

    static void rescued(ServerPlayer player, long generation) {
        try {
            sendStart(player, generation, RESCUE, NEAR_DEATH);
        } catch (RuntimeException failure) {
            log(player, failure);
        }
    }

    private static void sendStart(ServerPlayer player, long generation, byte phase, byte situation) {
        if (!CombatPresentation.supports(player, TYPE) || !player.isAlive() || !TimeStopManager.hasEmergencySession(player)
                || ServerRating.snapshot(player).emergencyGeneration() != generation || STARTED.containsKey(player)) return;
        RatingPresentation.sync(player);
        var payload = new AwakeningPresentationPayload(player.level().dimension().location(), generation, phase, situation);
        if (CombatPresentation.send(player, payload)) STARTED.put(player, payload);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void maintain(ServerTickEvent.Post event) {
        if (STARTED.isEmpty()) return;
        for (var player : event.getServer().getPlayerList().getPlayers()) {
            var started = STARTED.get(player);
            if (started != null && (!TimeStopManager.hasEmergencySession(player)
                    || !player.level().dimension().location().equals(started.dimension()))) end(player);
        }
    }

    private static void end(ServerPlayer player) {
        var started = STARTED.remove(player);
        if (started != null) CombatPresentation.send(player, new AwakeningPresentationPayload(started.dimension(),
                started.generation(), END, started.situation()));
    }

    @SubscribeEvent
    public static void dimensionChanged(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            COMBAT.remove(player);
            end(player);
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }

    @SubscribeEvent
    public static void clone(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer player) clear(player);
    }

    private static void clear(ServerPlayer player) {
        COMBAT.remove(player);
        STARTED.remove(player);
    }

    private static void log(ServerPlayer player, RuntimeException failure) {
        LogUtils.getLogger().debug("Unable to report awakening presentation for {}", player.getUUID(), failure);
    }

    private AwakeningCues() {}
}
