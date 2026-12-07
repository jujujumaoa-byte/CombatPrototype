package dev.combatprototype.rage;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.SafeDodge;
import dev.combatprototype.rage.MonsterRage.Tier;
import dev.combatprototype.threat.RedEyeThreats;
import dev.combatprototype.threat.ThreatEvents;
import dev.combatprototype.threat.VanillaMeleeThreats;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nullable;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Ravager;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static dev.combatprototype.threat.ThreatEvent.UNKNOWN_TICK;

/** Owns a single server revolt generation and its ordinary pressure gate. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class RedEyeRevolt {
    private static final int STUN_TICKS = 15;
    private static final int NATIVE_RECOVERY_TICKS = 5;
    private static final Set<RelativeMovement> KEEP_MOTION = Set.of(RelativeMovement.X, RelativeMovement.Y, RelativeMovement.Z);
    private static final Map<MinecraftServer, Runtime> SERVERS = new ConcurrentHashMap<>();

    public enum Phase { QUEUED, WARNING, SUPERARMOR }
    public enum EndReason { INTERRUPTED, COUNTERBROKEN, EXPIRED, CANCELLED }

    /** Timing uses the overworld server clock. Unknown ticks are -1. */
    public record Snapshot(Phase phase, UUID id, long phaseStartTick, long decisionTick, long armorEndTick) {}

    /** Server event for active phase changes and generation end. */
    public static final class PhaseChanged extends Event {
        private final LivingEntity core;
        private final Snapshot previous;
        private final Snapshot snapshot;
        private final EndReason endReason;

        private PhaseChanged(LivingEntity core, @Nullable Snapshot previous, @Nullable Snapshot snapshot,
                             @Nullable EndReason endReason) {
            this.core = core;
            this.previous = previous;
            this.snapshot = snapshot;
            this.endReason = endReason;
        }

        public LivingEntity core() { return core; }
        @Nullable public Snapshot previous() { return previous; }
        @Nullable public Snapshot snapshot() { return snapshot; }
        @Nullable public EndReason endReason() { return endReason; }
    }

    private static final class Runtime {
        final Map<LivingEntity, Session> sessions = new IdentityHashMap<>();
        final List<Control> controls = new ArrayList<>();
    }

    private static final class Session {
        final LivingEntity core;
        final ServerLevel level;
        final Tier tier;
        final UUID id = UUID.randomUUID();
        final Map<ServerPlayer, RedEyeThreats.Counterbreak> grants = new IdentityHashMap<>();
        Phase phase = Phase.QUEUED;
        long phaseStart;
        long decision = UNKNOWN_TICK;
        long armorEnd = UNKNOWN_TICK;
        long lastNativeAttack = UNKNOWN_TICK;
        long nativeCommittedUntil = UNKNOWN_TICK;
        RedEyeThreats.Warning warning;

        Session(LivingEntity core, ServerLevel level, Tier tier, long now) {
            this.core = core;
            this.level = level;
            this.tier = tier;
            phaseStart = now;
        }

        Snapshot snapshot() { return new Snapshot(phase, id, phaseStart, decision, armorEnd); }

        boolean valid() {
            return core.level() == level && core.isAlive() && !core.isRemoved() && MonsterRage.ownsRevolt(core, id);
        }
    }

    private record Control(Session source, ServerPlayer player, StunManager.ControlLease lease) {}

    /** Returns the active generation on the owning server thread. */
    @Nullable
    public static Snapshot snapshot(LivingEntity core) {
        Session session = session(core);
        if (session == null || !session.valid() || expired(session, ThreatEvents.now(session.level.getServer()))) return null;
        return session.snapshot();
    }

    /** Call only for an accepted effective hit against its legal canonical target, before ordinary pressure or stagger. */
    public static boolean onEffectiveHit(ServerPlayer player, LivingEntity core, boolean fullCharge) {
        Session session = session(core);
        if (session == null || !session.valid()) return false;
        Runtime runtime = SERVERS.get(session.level.getServer());
        long now = ThreatEvents.now(session.level.getServer());
        if (expired(session, now)) {
            finish(runtime, session, now, EndReason.EXPIRED);
            return false;
        }
        if (!RedEyeThreats.eligible(player, core) || !CombatTargets.legal(player, core, core)) return false;
        if (session.phase == Phase.WARNING && fullCharge && !EntityFreezeManager.isFrozen(core)
                && MonsterRage.interruptRevolt(core, session.id)) {
            finish(runtime, session, now, EndReason.INTERRUPTED);
            return true;
        }
        var grant = session.grants.get(player);
        if (session.phase == Phase.SUPERARMOR && (grant == RedEyeThreats.Counterbreak.PARRY
                || grant == RedEyeThreats.Counterbreak.AVOIDANCE && RedEyeThreats.avoidanceCurrent(session.warning))
                && MonsterRage.breakRevolt(core, session.id)) {
            finish(runtime, session, now, EndReason.COUNTERBROKEN);
            return true;
        }
        return false;
    }

    @SubscribeEvent
    public static void full(MonsterRage.Full event) {
        var core = event.core();
        if (!(core.level() instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        var server = level.getServer();
        var runtime = SERVERS.computeIfAbsent(server, ignored -> new Runtime());
        var session = new Session(core, level, event.snapshot().tier(), ThreatEvents.now(server));
        if (runtime.sessions.putIfAbsent(core, session) != null) return;
        if (!MonsterRage.lockRevolt(core, session.id)) {
            runtime.sessions.remove(core, session);
            return;
        }
        if (runtime.sessions.get(core) == session && session.valid()) changed(session, null);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void tick(ServerTickEvent.Post event) {
        var runtime = SERVERS.get(event.getServer());
        if (runtime == null) return;
        long now = ThreatEvents.now(event.getServer());
        for (var session : List.copyOf(runtime.sessions.values())) {
            if (runtime.sessions.get(session.core) == session) tick(runtime, session, now);
        }
        for (var control : List.copyOf(runtime.controls)) {
            if (control.player.level() != control.source.level || !control.player.isAlive() || control.player.isRemoved()
                    || control.source.core.level() != control.source.level || !control.source.core.isAlive()
                    || control.source.core.isRemoved() || control.lease.remainingTicks() == 0) release(runtime, control);
        }
    }

    private static void tick(Runtime runtime, Session session, long now) {
        if (!session.valid()) {
            finish(runtime, session, now, EndReason.CANCELLED);
            return;
        }
        if (session.phase == Phase.SUPERARMOR) {
            if (expired(session, now)) finish(runtime, session, now, EndReason.EXPIRED);
            else session.grants.keySet().removeIf(player -> player.level() != session.level || !player.isAlive() || player.isRemoved());
            return;
        }
        if (EntityFreezeManager.isFrozen(session.core)) {
            if (session.phase == Phase.WARNING) requeue(runtime, session, now);
            return;
        }
        if (session.phase == Phase.QUEUED) {
            if (now > session.phaseStart && nativeSafe(session, now)) warn(runtime, session, now);
        } else if (now >= session.decision) {
            if (now == session.decision && nativeSafe(session, now)) decide(runtime, session, now);
            else requeue(runtime, session, now);
        }
    }

    private static void warn(Runtime runtime, Session session, long now) {
        long decision = now + warningTicks(session);
        var warning = RedEyeThreats.warn(session.level, session.core, session.id, session.warning, now, decision, geometry(session));
        if (warning == null) {
            finish(runtime, session, now, EndReason.CANCELLED);
            return;
        }
        session.warning = warning;
        if (!current(runtime, session) || EntityFreezeManager.isFrozen(session.core)) {
            RedEyeThreats.expire(warning, now);
            return;
        }
        var previous = session.snapshot();
        session.phase = Phase.WARNING;
        session.phaseStart = now;
        session.decision = decision;
        changed(session, previous);
    }

    private static void requeue(Runtime runtime, Session session, long now) {
        var previous = session.snapshot();
        session.phase = Phase.QUEUED;
        session.phaseStart = now;
        session.decision = UNKNOWN_TICK;
        expireWarning(session, now);
        if (current(runtime, session)) changed(session, previous);
    }

    private static void decide(Runtime runtime, Session session, long now) {
        var previous = session.snapshot();
        int armorTicks = armorTicks(session);
        if (!MonsterRage.decideRevolt(session.core, session.id)) {
            finish(runtime, session, now, EndReason.CANCELLED);
            return;
        }
        session.phase = Phase.SUPERARMOR;
        session.phaseStart = now;
        session.decision = now;
        session.armorEnd = now + armorTicks;
        RedEyeThreats.resolve(session.warning, geometry(session), now, () -> current(runtime, session),
                player -> hitControl(runtime, session, player), session.grants::put);
        if (current(runtime, session)) changed(session, previous);
    }

    private static boolean hitControl(Runtime runtime, Session session, ServerPlayer player) {
        if (!current(runtime, session) || !RedEyeThreats.eligible(player, session.core)) return false;
        var lease = StunManager.holdForKeepingImpulse(player, STUN_TICKS);
        if (lease == null) return false;
        if (!current(runtime, session) || !RedEyeThreats.eligible(player, session.core)) {
            lease.close();
            return false;
        }
        runtime.controls.add(new Control(session, player, lease));
        if (!player.isPassenger()) knockBack(session.core, player);
        return true;
    }

    private static void knockBack(LivingEntity core, ServerPlayer player) {
        Vec3 from = player.position();
        Vec3 radial = from.subtract(core.getBoundingBox().getCenter()).multiply(1, 0, 1).normalize();
        if (radial.lengthSqr() == 0) radial = Vec3.directionFromRotation(0, core.getYHeadRot());
        Vec3 to = SafeDodge.destination(player, from, radial);
        if (to.distanceToSqr(from) < 1.0E-10) return;
        Vec3 motion = player.getDeltaMovement();
        float fallDistance = player.fallDistance;
        player.connection.teleport(to.x, to.y, to.z, player.getYRot(), player.getXRot(), KEEP_MOTION);
        player.setDeltaMovement(motion);
        player.fallDistance = fallDistance;
    }

    private static boolean expired(Session session, long now) {
        return session.phase == Phase.SUPERARMOR && now >= session.armorEnd;
    }

    private static boolean current(Runtime runtime, Session session) {
        return runtime.sessions.get(session.core) == session && session.valid();
    }

    private static void expireWarning(Session session, long now) {
        if (session.warning != null) RedEyeThreats.expire(session.warning, now);
    }

    private static void finish(Runtime runtime, Session session, long now, EndReason reason) {
        if (!runtime.sessions.remove(session.core, session)) return;
        MonsterRage.releaseRevolt(session.core, session.level, session.id);
        session.grants.clear();
        expireWarning(session, now);
        NeoForge.EVENT_BUS.post(new PhaseChanged(session.core, session.snapshot(), null, reason));
    }

    private static void changed(Session session, @Nullable Snapshot previous) {
        NeoForge.EVENT_BUS.post(new PhaseChanged(session.core, previous, session.snapshot(), null));
    }

    private static void release(Runtime runtime, Control control) {
        if (runtime.controls.remove(control)) control.lease.close();
    }

    @Nullable
    private static Session session(LivingEntity core) {
        if (core == null || !(core.level() instanceof ServerLevel level) || !level.getServer().isSameThread()) return null;
        var runtime = SERVERS.get(level.getServer());
        var session = runtime == null ? null : runtime.sessions.get(core);
        return session != null && session.level == level ? session : null;
    }

    private static RevoltGeometry geometry(Session session) {
        return switch (session.tier) {
            case LIGHT -> new RevoltGeometry(session.core.getBoundingBox(), 1.0, 0.5);
            case ORDINARY -> new RevoltGeometry(session.core.getBoundingBox(), 1.25, 0.75);
            case ELITE -> new RevoltGeometry(session.core.getBoundingBox(), 1.25 + eliteSize(session.core) * 0.125, 0.75);
            case HEAVY -> new RevoltGeometry(session.core.getBoundingBox(), 1.5, 1.0);
        };
    }

    private static int eliteSize(LivingEntity core) {
        float size = Math.max(core.getBbWidth(), core.getBbHeight());
        return size >= 3.0F ? 2 : size >= 2.0F ? 1 : 0;
    }

    private static int warningTicks(Session session) {
        return switch (session.tier) {
            case LIGHT -> 8;
            case ORDINARY -> 10;
            case ELITE -> 10 + eliteSize(session.core);
            case HEAVY -> 12;
        };
    }

    private static int armorTicks(Session session) {
        return switch (session.tier) {
            case LIGHT, ORDINARY -> CombatConfig.REVOLT_ORDINARY_ARMOR_TICKS.get();
            case ELITE -> switch (eliteSize(session.core)) {
                case 0 -> CombatConfig.REVOLT_SMALL_ELITE_ARMOR_TICKS.get();
                case 1 -> CombatConfig.REVOLT_LARGE_ELITE_ARMOR_TICKS.get();
                default -> CombatConfig.REVOLT_GIANT_ELITE_ARMOR_TICKS.get();
            };
            case HEAVY -> CombatConfig.REVOLT_HEAVY_ARMOR_TICKS.get();
        };
    }

    /** Native hooks observe attacks; the revolt decision moves when a native commitment owns the tick. */
    public static void nativeAttack(LivingEntity attacker) {
        var session = session(attacker);
        if (session != null) session.lastNativeAttack = ThreatEvents.now(session.level.getServer());
    }

    public static void nativeCommitment(LivingEntity attacker, int ticks) {
        var session = session(attacker);
        if (session != null) session.nativeCommittedUntil = ThreatEvents.now(session.level.getServer()) + ticks;
    }

    /** Only the supported vanilla melee goals call this before resetting their own attack cooldown. */
    public static boolean recovering(LivingEntity attacker) {
        var session = session(attacker);
        return session != null && session.phase == Phase.SUPERARMOR
                && ThreatEvents.now(session.level.getServer()) < session.decision + NATIVE_RECOVERY_TICKS;
    }

    private static boolean nativeSafe(Session session, long now) {
        var core = session.core;
        if (now <= session.nativeCommittedUntil || session.lastNativeAttack != UNKNOWN_TICK
                && now < session.lastNativeAttack + NATIVE_RECOVERY_TICKS
                || StunManager.isStunned(core) || CombatStatus.hasActionSession(core)) return false;
        if (core instanceof IronGolem golem) return !VanillaMeleeThreats.hasWindup(golem) && golem.getAttackAnimationTick() == 0;
        if (core instanceof AbstractSkeleton skeleton) return !skeleton.isUsingItem();
        if (core instanceof Ravager ravager) return ravager.getAttackTick() == 0 && ravager.getRoarTick() == 0 && ravager.getStunnedTick() == 0;
        if (core instanceof Warden warden) return !warden.getBrain().hasMemoryValue(MemoryModuleType.SONIC_BOOM_SOUND_DELAY)
                && !warden.hasPose(Pose.ROARING) && !warden.hasPose(Pose.EMERGING) && !warden.hasPose(Pose.DIGGING);
        return true;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void observeDirectAttack(LivingIncomingDamageEvent event) {
        if (event.getSource().getDirectEntity() instanceof LivingEntity attacker && event.getSource().getEntity() == attacker)
            nativeAttack(attacker);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void observeProjectile(EntityJoinLevelEvent event) {
        if (event.getEntity() instanceof Projectile projectile && projectile.getOwner() instanceof LivingEntity attacker)
            nativeAttack(attacker);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) {
        if (!event.isCanceled() && event.getEntity().level() instanceof ServerLevel level) forget(level, event.getEntity());
    }

    @SubscribeEvent
    public static void leave(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof LivingEntity living) forget(level, living);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity().level() instanceof ServerLevel level) forget(level, event.getEntity());
    }

    @SubscribeEvent
    public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity().level() instanceof ServerLevel level) forget(level, event.getEntity());
    }

    private static void forget(ServerLevel level, LivingEntity entity) {
        if (!level.getServer().isSameThread()) return;
        var runtime = SERVERS.get(level.getServer());
        if (runtime == null) return;
        var session = runtime.sessions.get(entity);
        if (session != null && session.level == level) finish(runtime, session, ThreatEvents.now(level.getServer()), EndReason.CANCELLED);
        if (entity instanceof ServerPlayer player) {
            for (var other : runtime.sessions.values()) other.grants.remove(player);
        }
        for (var control : List.copyOf(runtime.controls)) {
            if (control.player == entity || control.source.core == entity && control.source.level == level) release(runtime, control);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        var runtime = SERVERS.remove(event.getServer());
        if (runtime == null) return;
        for (var control : List.copyOf(runtime.controls)) release(runtime, control);
        for (var session : runtime.sessions.values()) MonsterRage.releaseRevolt(session.core, session.level, session.id);
    }

    private RedEyeRevolt() {}
}
