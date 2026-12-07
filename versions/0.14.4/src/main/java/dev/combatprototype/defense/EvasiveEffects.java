package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.network.DerivedSkillStatePayload;
import dev.combatprototype.network.DerivedSkillSync;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Real phase/dodge state. It never writes the persistent Entity invulnerable or noPhysics flags. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class EvasiveEffects {
    private static final Map<UUID, Evasion> ACTIVE = new HashMap<>();
    private static final ThreadLocal<ServerPlayer> INTERNAL_MOVEMENT = new ThreadLocal<>();

    private static final class Evasion implements ParryEffects.RunningEffect {
        final UUID source = UUID.randomUUID();
        final ServerPlayer player;
        final ResourceKey<Level> dimension;
        final ParryOutcome outcome;
        final long started;
        final int ticks;
        boolean active = true;
        Evasion(ServerPlayer player, ParryOutcome outcome, int ticks) {
            this.player = player; this.outcome = outcome; this.ticks = ticks;
            dimension = player.level().dimension(); started = ParryManager.clock(player);
        }
        @Override public boolean isActive() {
            return active && ACTIVE.get(player.getUUID()) == this && player.isAlive() && !player.isRemoved()
                    && !player.isSpectator() && player.level().dimension().equals(dimension) && elapsed() < ticks;
        }
        private long elapsed() {
            long now = ParryManager.clock(player);
            return now < started ? Long.MAX_VALUE : now - started;
        }
        @Override public UUID sourceId() { return source; }
        @Override public int remainingTicks() { return isActive() ? (int)Math.max(0, ticks - elapsed()) : 0; }
        @Override public void stop() {
            if (!active) return;
            active = false;
            ACTIVE.remove(player.getUUID(), this);
            if (outcome == ParryOutcome.PHASE) {
                PhaseDashManager.clearPending(player);
                syncPhase(this, false);
            }
            ParryManager.effectEnded(player, this);
        }
    }

    public static ParryEffects.RunningEffect start(ServerPlayer player, ParryOutcome outcome) {
        if (player.level().isClientSide || !player.isAlive() || player.isRemoved() || player.isSpectator()
                || outcome == null || outcome == ParryOutcome.TIME_STOP) return null;
        Evasion previous = ACTIVE.get(player.getUUID());
        if (previous != null) {
            if (previous.player == player && previous.isActive()) return null;
            previous.stop();
        }
        Evasion evasion = new Evasion(player, outcome,
                outcome == ParryOutcome.PHASE ? CombatConfig.PHASE_TICKS.get() : CombatConfig.DODGE_TICKS.get());
        if (outcome == ParryOutcome.PHASE) {
            PhaseDashManager.clearPending(player);
            ChargeManager.cancel(player);
            SwordSlashHandler.cancel(player);
            player.stopUsingItem();
            ACTIVE.put(player.getUUID(), evasion);
            syncPhase(evasion, true);
            return evasion;
        }
        // Dismount first so a following vehicle tick cannot overwrite the safe player position.
        player.stopRiding();
        // Other mods can veto dismounting. In that case zero displacement is the only safe
        // result; keep the accepted dodge immunity instead of teleporting an attached passenger.
        Vec3 destination = player.position();
        if (!player.isPassenger()) {
            Vec3 direction = RetreatMovement.direction(player);
            double distance = CombatConfig.DODGE_DISTANCE.get();
            double length = direction.horizontalDistance();
            destination = !Double.isFinite(length) || length < 1.0E-3
                    ? SafeDodge.destination(player, distance)
                    : SafeDodge.destination(player, destination, new Vec3(direction.x * distance / length, 0, direction.z * distance / length));
        }
        ACTIVE.put(player.getUUID(), evasion);
        try {
            moveInternally(player, destination, false);
        } catch (RuntimeException error) {
            evasion.stop();
            throw error;
        }
        return evasion;
    }
    /** The shared movement scope keeps defensive history/cooldown cleanup from treating a skill as an external teleport. */
    static void moveInternally(ServerPlayer player, Vec3 destination, boolean preserveMotion) {
        ServerPlayer outer = INTERNAL_MOVEMENT.get();
        INTERNAL_MOVEMENT.set(player);
        try {
            player.connection.teleport(destination.x, destination.y, destination.z, player.getYRot(), player.getXRot(),
                    preserveMotion ? Set.of(RelativeMovement.X, RelativeMovement.Y, RelativeMovement.Z) : Set.of());
        } finally {
            if (outer == null) INTERNAL_MOVEMENT.remove(); else INTERNAL_MOVEMENT.set(outer);
        }
    }
    private static Evasion current(Entity entity) {
        Evasion evasion = ACTIVE.get(entity.getUUID());
        return evasion != null && evasion.player == entity && evasion.isActive() ? evasion : null;
    }
    public static boolean isPhased(Entity entity) { Evasion active = current(entity); return active != null && active.outcome == ParryOutcome.PHASE; }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void phaseImpact(ProjectileImpactEvent event) {
        if (event.getRayTraceResult() instanceof EntityHitResult hit && CombatStatus.isPhased(hit.getEntity()))
            event.setCanceled(true);
    }

    static boolean endPhase(ServerPlayer player, UUID source, boolean derivedStarted) { return endPhase(player,source,derivedStarted?ParryCost.JAB:0); }
    static boolean endPhase(ServerPlayer player, UUID source, int cost) {
        Evasion active = current(player);
        if (active == null || active.outcome != ParryOutcome.PHASE || !active.source.equals(source)) return false;
        if(cost>0) ParryManager.derivedStarted(player,source,cost);
        active.stop();
        return true;
    }
    public record Snapshot(UUID source, ParryOutcome outcome, int remainingTicks) {}

    private static void syncPhase(Evasion evasion, boolean active) {
        DerivedSkillSync.nearby(evasion.player, phaseSnapshot(evasion, active));
    }

    private static DerivedSkillStatePayload phaseSnapshot(Evasion evasion, boolean active) {
        return new DerivedSkillStatePayload(DerivedSkillStatePayload.PHASE_COLLISION, active, evasion.source,
                evasion.player.getUUID(), evasion.dimension.location(), evasion.player.position(), 0,
                evasion.started, evasion.started + evasion.ticks);
    }

    @SubscribeEvent
    public static void tracking(PlayerEvent.StartTracking event) {
        var evasion = current(event.getTarget());
        if (evasion != null && evasion.outcome == ParryOutcome.PHASE && event.getEntity() instanceof ServerPlayer viewer)
            DerivedSkillSync.send(viewer, phaseSnapshot(evasion, true));
    }

    public static Snapshot snapshot(ServerPlayer player) {
        Evasion e = current(player);
        return e == null ? null : new Snapshot(e.source, e.outcome, e.remainingTicks());
    }
    public static boolean isDodging(Entity entity) { Evasion active = current(entity); return active != null && active.outcome == ParryOutcome.DODGE; }
    public static boolean isInternalMovement(Entity entity) { return INTERNAL_MOVEMENT.get() == entity; }
    public static boolean immuneTo(Entity entity, DamageSource source) {
        Evasion active = current(entity);
        if (active == null || source == null) return false;
        if (active.outcome == ParryOutcome.DODGE) return dodgeProtects(source, true);
        if (!source.is(DamageTypes.FELL_OUT_OF_WORLD)) return true;
        return CombatConfig.PHASE_IMMUNE_VOID.get();
    }
    /** Existing dodge damage coverage, with the explicit micro-dodge fall exception. */
    public static boolean dodgeProtects(DamageSource source, boolean includeFall) {
        return source != null && (includeFall || !source.is(DamageTypeTags.IS_FALL))
                && (!source.is(DamageTypes.FELL_OUT_OF_WORLD) || CombatConfig.DODGE_IMMUNE_VOID.get());
    }
    public static void cancel(Entity entity) {
        Evasion evasion = ACTIVE.get(entity.getUUID());
        if (evasion != null && evasion.player == entity) evasion.stop();
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tick(ServerTickEvent.Post event) {
        for (Evasion evasion : new ArrayList<>(ACTIVE.values())) if (!evasion.isActive()) evasion.stop();
    }
    @SubscribeEvent public static void death(LivingDeathEvent event) { cancel(event.getEntity()); }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) { if (!event.getLevel().isClientSide) cancel(event.getEntity()); }
    @SubscribeEvent public static void teleport(EntityTeleportEvent event) { if (!isInternalMovement(event.getEntity()) && !dev.combatprototype.finisher.FinisherManager.isInternalMovement(event.getEntity())) cancel(event.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { cancel(event.getEntity()); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) { cancel(event.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone event) { cancel(event.getOriginal()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { cancel(event.getEntity()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        for (Evasion evasion : new ArrayList<>(ACTIVE.values())) evasion.stop();
        ACTIVE.clear(); INTERNAL_MOVEMENT.remove();
    }
    private EvasiveEffects() {}
}
