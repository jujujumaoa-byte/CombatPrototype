package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Independent receipt-clock deadlines. Never changes shared parry cooldown or vanilla hurt frames. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class MicroDodgeManager {
    private static final Map<UUID, Dodge> PLAYERS = new HashMap<>();
    private static final int PASS_COOLDOWN_TICKS = 120;
    private record PassPair(UUID dodger, UUID target) {}
    private static final Map<PassPair, Long> NEXT_PASS = new HashMap<>();
    private static final class Dodge {
        final ServerPlayer player;
        final ResourceKey<Level> dimension;
        final long started;
        final int protectionTicks;
        int cooldownTicks;
        boolean protectedNow = true;
        Dodge(ServerPlayer player) {
            this.player = player; dimension = player.level().dimension(); started = ParryManager.clock(player);
            protectionTicks = CombatConfig.MICRO_DODGE_TICKS.get(); cooldownTicks = CombatConfig.MICRO_DODGE_COOLDOWN.get();
        }
        boolean valid() {
            return player.isAlive() && !player.isRemoved() && !player.isSpectator()
                    && player.level().dimension() == dimension && ParryManager.clock(player) >= started;
        }
        int remaining(int ticks) { return valid() ? (int)Math.max(0L, ticks - (ParryManager.clock(player) - started)) : 0; }
    }

    /** Called only by the shared fresh-use-token router after its cooldown and input-clock validation. */
    static boolean tryStart(ServerPlayer player, long token, float forward, float left) {
        if (!CombatConfig.MICRO_DODGE_ENABLED.get() || !ParryManager.eligibleForParry(player)
                || ParryManager.ordinaryBalance(player) <= 0
                || TimeStopManager.isOwnerActive(player) || EvasiveEffects.isPhased(player) || player.isPassenger()
                || cooldownRemaining(player) > 0) return false;
        var requested = DirectionalDodge.request(forward, left, player.getYRot(), CombatConfig.MICRO_DODGE_DISTANCE.get());
        if (requested == null) return false;
        Vec3 from = player.position();
        long now = ParryManager.clock(player);
        var step = SafeDodge.micro(player, new Vec3(requested.x(), 0, requested.z()),
                CombatConfig.MICRO_DODGE_REACH.get(), CombatConfig.MICRO_DODGE_CLEARANCE.get(),
                target -> now >= NEXT_PASS.getOrDefault(new PassPair(player.getUUID(), target.getUUID()), Long.MIN_VALUE));
        Vec3 to = step.destination();
        if (to.subtract(from).horizontalDistanceSqr() < 1.0E-8) return false;
        // Relative XYZ position flags retain the client's external velocity, including falling motion.
        // No damage call, resetFallDistance, invulnerableTime write, persistent flag, or fall immunity.
        EvasiveEffects.moveInternally(player, to, true);
        Vec3 actual = player.position();
        if (actual.subtract(from).horizontalDistanceSqr() < 1.0E-8) return false;
        boolean crossedTarget = step.crossed() != null && actual.distanceToSqr(to) < 1.0E-8;
        if (crossedTarget) {
            NEXT_PASS.put(new PassPair(player.getUUID(), step.crossed().getUUID()), now + PASS_COOLDOWN_TICKS);
            ZombieTrial.interrupt(step.crossed());
            StunManager.stun(step.crossed(), CombatConfig.MICRO_DODGE_STUN_TICKS.get());
        }
        Dodge dodge = new Dodge(player);
        PLAYERS.put(player.getUUID(), dodge);
        NeoForge.EVENT_BUS.post(new MicroDodgeEvent(player, token, dodge.started, from, actual,
                dodge.protectionTicks, dodge.cooldownTicks,crossedTarget));
        return true;
    }

    public static double punchStep(ServerPlayer player,Vec3 step) {
        Vec3 from=player.position();
        Vec3 to=SafeDodge.sweepSolid(player,from,step);
        if(from.distanceToSqr(to)<1.0E-8) return 0;
        EvasiveEffects.moveInternally(player,to,true);
        return from.distanceTo(player.position());
    }
    public static void spendStep(ServerPlayer player) {
        var dodge=new Dodge(player);
        dodge.protectedNow=false;
        PLAYERS.put(player.getUUID(),dodge);
    }
    private static Dodge current(Entity entity) {
        Dodge dodge = PLAYERS.get(entity.getUUID());
        return dodge != null && dodge.player == entity && dodge.valid() ? dodge : null;
    }
    public static int cooldownRemaining(Entity entity) {
        Dodge dodge = current(entity); return dodge == null ? 0 : dodge.remaining(dodge.cooldownTicks);
    }

    static void clearCooldown(ServerPlayer player) {
        var dodge = current(player);
        if (dodge != null) dodge.cooldownTicks = 0;
    }
    public static int protectionRemaining(Entity entity) {
        Dodge dodge = current(entity); return dodge == null || !dodge.protectedNow ? 0 : dodge.remaining(dodge.protectionTicks);
    }
    public static boolean immuneTo(Entity entity, DamageSource source) {
        return protectionRemaining(entity) > 0 && EvasiveEffects.dodgeProtects(source, false);
    }
    public static long protectionKey(Entity entity){Dodge dodge=current(entity);return dodge==null||protectionRemaining(entity)<=0?-1:dodge.started;}
    public static java.util.List<ServerPlayer> protectedPlayers(){
        return PLAYERS.values().stream().filter(d->protectionRemaining(d.player)>0).map(d->d.player).toList();
    }
    public static void clear(Entity entity) {
        Dodge dodge = PLAYERS.get(entity.getUUID());
        if (dodge != null && dodge.player == entity) PLAYERS.remove(entity.getUUID(), dodge);
        PerfectDodgeManager.clear(entity);
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        NEXT_PASS.values().removeIf(deadline -> deadline <= now);
        PLAYERS.values().removeIf(dodge -> !dodge.valid()
                || dodge.remaining(dodge.cooldownTicks) == 0 && dodge.remaining(dodge.protectionTicks) == 0);
    }
    @SubscribeEvent public static void teleport(EntityTeleportEvent event) {
        if (EvasiveEffects.isInternalMovement(event.getEntity())) return;
        Dodge dodge = current(event.getEntity());
        if (dodge != null) {dodge.protectedNow = false;PerfectDodgeManager.clear(event.getEntity());} // Retain this world's independent cooldown.
    }
    @SubscribeEvent public static void death(LivingDeathEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone event) { clear(event.getOriginal()); clear(event.getEntity()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        PLAYERS.clear();
        NEXT_PASS.clear();
    }
    private MicroDodgeManager() {}
}
