package dev.combatprototype.attack;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.feedback.CombatSubtitles;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One refreshing layer, sampled at the start of a later melee attack. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class BlackFlashReward {
    private record Buff(ServerPlayer player, long expires, float multiplier) {}
    private static final Map<UUID, Buff> BUFFS = new HashMap<>();

    static void grant(ServerPlayer player) {
        BUFFS.put(player.getUUID(), new Buff(player, ParryManager.clock(player) + CombatConfig.BLACK_FLASH_BUFF_TICKS.get(),
                CombatConfig.BLACK_FLASH_BUFF_MULTIPLIER.get().floatValue()));
        player.setHealth((float) Math.min(player.getMaxHealth(), player.getHealth() + CombatConfig.BLACK_FLASH_HEAL.get()));
        CombatSubtitles.blackFlash(player);
    }

    public static float multiplier(ServerPlayer player) {
        Buff buff = current(player);
        return buff == null ? 1.0F : buff.multiplier;
    }

    public static int remaining(ServerPlayer player) {
        Buff buff = current(player);
        return buff == null ? 0 : (int) (buff.expires - ParryManager.clock(player));
    }

    private static Buff current(ServerPlayer player) {
        Buff buff = BUFFS.get(player.getUUID());
        return buff != null && buff.player == player && player.isAlive() && !player.isRemoved()
                && ParryManager.clock(player) < buff.expires ? buff : null;
    }

    private static void clear(Entity entity) {
        Buff buff = BUFFS.get(entity.getUUID());
        if (buff != null && buff.player == entity) BUFFS.remove(entity.getUUID(), buff);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        BUFFS.values().removeIf(buff -> buff.expires <= now || buff.player.isRemoved() || !buff.player.isAlive());
    }
    @SubscribeEvent public static void death(LivingDeathEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone event) { clear(event.getOriginal()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { BUFFS.clear(); }

    private BlackFlashReward() {}
}
