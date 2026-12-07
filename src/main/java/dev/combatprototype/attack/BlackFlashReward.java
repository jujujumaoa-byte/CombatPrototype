package dev.combatprototype.attack;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.feedback.CombatSubtitles;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Owns the refreshing reward and resolves each eligible attack under its server profile. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class BlackFlashReward {
    private static final class Buff {
        final ServerPlayer player;
        final long expires;
        final float multiplier;
        final boolean single;
        boolean reserved;
        Buff(ServerPlayer player, long expires, float multiplier, boolean single) {
            this.player=player; this.expires=expires; this.multiplier=multiplier; this.single=single;
        }
    }

    public static int duration() {
        return dev.combatprototype.config.TrialProfiles.singleBlackFollowup() ? 120 : CombatConfig.BLACK_FLASH_BUFF_TICKS.get();
    }

    /** One transaction per input. A rejected contact releases its claim before the next target. */
    public static final class Attack {
        private final ServerPlayer player;
        private final float original;
        private float confirmed;
        public Attack(ServerPlayer player) {
            this.player=player;
            var buff=current(player);
            original=buff!=null && !buff.single ? buff.multiplier : 1;
        }
        public boolean contact(net.minecraft.world.entity.LivingEntity core, java.util.function.Function<Float,Boolean> hurt) {
            return RevoltAttackResult.observeNative(player, core, null, () -> contact(core, hurt, null));
        }
        boolean contact(net.minecraft.world.entity.LivingEntity core, java.util.function.Function<Float,Boolean> hurt, BooleanSupplier effective) {
            if (confirmed>0) return hurt.apply(confirmed);
            var buff=current(player);
            if (buff==null || !buff.single || buff.reserved) return hurt.apply(original);
            buff.reserved=true;
            float health=effective==null?core.getHealth():0, absorption=effective==null?core.getAbsorptionAmount():0;
            try { return hurt.apply(buff.multiplier); }
            finally {
                buff.reserved=false;
                if (effective!=null?effective.getAsBoolean():core.getHealth()<health||core.getAbsorptionAmount()<absorption) {
                    confirmed=buff.multiplier;
                    if (BUFFS.remove(player.getUUID(),buff))
                        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new BlackFollowupSpent(player,core.position()));
                }
            }
        }
    }
    private static final Map<UUID, Buff> BUFFS = new HashMap<>();

    static void grant(ServerPlayer player) {
        boolean single=dev.combatprototype.config.TrialProfiles.singleBlackFollowup();
        BUFFS.put(player.getUUID(), new Buff(player, ParryManager.clock(player)+duration(),
                single ? 2 : CombatConfig.BLACK_FLASH_BUFF_MULTIPLIER.get().floatValue(),single));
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
