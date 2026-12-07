package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Independent one-use full charge granted by the existing perfect-dodge adjudicator. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class PerfectDodgePunch {
    private static final int DURATION_TICKS = 80;
    private record Reward(ServerPlayer player, long expires) {}
    private static final Map<UUID, Reward> REWARDS = new HashMap<>();

    static void grant(ServerPlayer player) {
        REWARDS.put(player.getUUID(), new Reward(player, ParryManager.clock(player) + DURATION_TICKS));
    }

    private static boolean valid(Reward reward, long now) {
        return reward.player.isAlive() && !reward.player.isRemoved() && !reward.player.isSpectator() && now < reward.expires;
    }

    private static Reward current(ServerPlayer player) {
        var reward = REWARDS.get(player.getUUID());
        return reward != null && reward.player == player && valid(reward, ParryManager.clock(player)) ? reward : null;
    }

    public static int remaining(ServerPlayer player) {
        var reward = current(player);
        return reward == null ? 0 : (int) (reward.expires - ParryManager.clock(player));
    }

    public static boolean consume(ServerPlayer player) {
        var reward = current(player);
        return reward != null && player.getMainHandItem().isEmpty() && !player.isShiftKeyDown()
                && REWARDS.remove(player.getUUID(), reward);
    }

    private static void clear(Entity entity) {
        var reward = REWARDS.get(entity.getUUID());
        if (reward != null && reward.player == entity) REWARDS.remove(entity.getUUID(), reward);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        REWARDS.values().removeIf(reward -> !valid(reward, now));
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) { if (!event.isCanceled()) clear(event.getEntity()); }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) { if (!event.getLevel().isClientSide) clear(event.getEntity()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone event) { clear(event.getOriginal()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { REWARDS.clear(); }

    private PerfectDodgePunch() {}
}
