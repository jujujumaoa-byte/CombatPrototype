package dev.combatprototype.attack;

import dev.combatprototype.CombatMod;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.GrabOwnership;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryEligibilityHistory;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.input.DerivedActions;
import dev.combatprototype.input.DerivedInputReceipt;
import dev.combatprototype.input.DerivedTap;
import dev.combatprototype.network.GrabStatePayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Own-time-stop/empty-hand double-press buffer and one-target, server-authoritative three-hit session. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class TimeStopGrabManager {
    private static final Map<UUID, Pending> PENDING = new HashMap<>();
    private static final Map<UUID, Grab> ACTIVE = new HashMap<>();
    public static Predicate<Entity> clientActive = ignored -> false;

    private static final class Pending {
        final DerivedTap tap;
        boolean expirationQueued;
        int targetId;
        Pending(ServerPlayer p, UUID source, long token, long now) {
            tap = new DerivedTap(p, source, token, now);
        }
    }
    private static final class Grab {
        final ServerPlayer player;
        final LivingEntity target;
        final ResourceKey<Level> dimension;
        final UUID defenseSource;
        final long token, started;
        final int count, interval, finalStun;
        final GrabTimeline timeline;
        final float damage;
        final StunManager.ControlLease control;
        final GrabOwnership ownership;
        final net.minecraft.world.phys.Vec3 actorStart, targetStart;
        final net.minecraft.world.phys.Vec3 grip;
        int hitIndex;
        int windupIndex;
        boolean processing;
        Grab(ServerPlayer p, LivingEntity target, UUID defenseSource, long token, StunManager.ControlLease control, GrabOwnership ownership) {
            player = p; this.target = target; this.token = token; this.control = control;
            this.defenseSource = defenseSource;
            this.ownership = ownership;
            dimension = p.level().dimension(); started = ParryManager.clock(p);
            count = CombatConfig.GRAB_PUNCH_COUNT.get(); interval = CombatConfig.GRAB_INTERVAL_TICKS.get();
            timeline = new GrabTimeline(CombatConfig.GRAB_FIRST_HIT_TICKS.get(), interval,
                    CombatConfig.GRAB_WINDUP_TICKS.get(), CombatConfig.GRAB_PULL_TICKS.get(), count);
            finalStun = CombatConfig.GRAB_FINAL_STUN_TICKS.get(); damage = CombatConfig.GRAB_PUNCH_DAMAGE.get().floatValue();
            actorStart = p.position(); targetStart = target.position();
            grip = GrabPull.anchor(p, target);
        }
    }
    private static final class HitScope {
        final Grab grab;
        final DamageSource source;
        boolean attackPermit = true;
        HitScope(Grab grab, DamageSource source) { this.grab = grab; this.source = source; }
    }
    private static final ThreadLocal<HitScope> HIT = new ThreadLocal<>();

    public static boolean isActorActive(Entity actor) {
        if (actor.level().isClientSide) return clientActive.test(actor);
        Grab grab = ACTIVE.get(actor.getUUID());
        return grab != null && grab.player == actor;
    }
    public static int hitIndex(ServerPlayer actor) {
        Grab grab = ACTIVE.get(actor.getUUID()); return grab == null || grab.player != actor ? 0 : grab.hitIndex;
    }
    public static void cancelPending(ServerPlayer player) {
        Pending pending = PENDING.get(player.getUUID());
        if (pending != null && pending.tap.player == player) PENDING.remove(player.getUUID(), pending);
    }
    public static void cancelPending(ServerPlayer player, long token) {
        Pending pending = PENDING.get(player.getUUID());
        if (pending != null && pending.tap.player == player && pending.tap.sequence == token) PENDING.remove(player.getUUID(), pending);
    }
    private static boolean validActor(ServerPlayer p) {
        return p.isAlive() && !p.isRemoved() && !p.isSpectator() && p.getMainHandItem().isEmpty()
                && p.containerMenu == p.inventoryMenu && !StunManager.isStunned(p)
                && !EntityFreezeManager.isFrozen(p) && !EvasiveEffects.isPhased(p);
    }
    private static boolean validPending(Pending p) {
        ServerPlayer player = p.tap.player;
        return validActor(player) && !CombatStatus.hasActionSession(player)
                && p.tap.matches(player, TimeStopManager.sourceId(player));
    }

    public static void checkPendingEquipment(ServerPlayer player) {
        var pending = PENDING.get(player.getUUID());
        if (pending != null && !pending.tap.equipmentMatches(player)) PENDING.remove(player.getUUID(), pending);
    }

    public static boolean waitingForRelease(ServerPlayer player) {
        var pending = PENDING.get(player.getUUID());
        return pending != null && pending.tap.player == player && !pending.tap.released() && validPending(pending);
    }

    /** Called after ChargeManager replay/eligibility validation, for a fresh physical START edge. */
    public static boolean onAttackPress(ServerPlayer player, long token, long receivedNanos) {
        if (DerivedActions.preparing(player) || waitingForRelease(player)) return true;
        Pending previous = PENDING.get(player.getUUID());
        if (previous != null && previous.tap.player == player && previous.tap.released()) {
            PENDING.remove(player.getUUID(), previous);
            if (validPending(previous) && previous.tap.inWindow(receivedNanos)) {
                // Both presses are consumed even on a failed grab: never add an ordinary first punch.
                tryStart(player, token, previous.tap);
                return true;
            }
            if (validPending(previous) && AttackWindup.ordinary(player, previous.tap.sequence, previous.targetId)) return true;
        }
        UUID source = TimeStopManager.sourceId(player);
        if (source != null && validActor(player) && !CombatStatus.hasActionSession(player))
            PENDING.put(player.getUUID(), new Pending(player, source, token, receivedNanos));
        else cancelPending(player);
        return false;
    }

    /** A short release is deferred only in this own-time-stop empty-hand context. Full charges stay unchanged. */
    public static boolean deferShortRelease(ServerPlayer player, long token, int targetId, long receivedNanos) {
        Pending pending = PENDING.get(player.getUUID());
        if (pending == null || pending.tap.player != player || pending.tap.sequence != token) return false;
        if (!validPending(pending) || !pending.tap.inWindow(receivedNanos)) {
            PENDING.remove(player.getUUID(), pending); return false;
        }
        if (!pending.tap.release(player, token)) return false;
        pending.targetId = targetId;
        return true;
    }

    private static boolean tryStart(ServerPlayer player, long token, DerivedTap first) {
        if (CombatStatus.hasActionSession(player) || !validActor(player)
                || !first.matches(player, TimeStopManager.sourceId(player))) return false;
        Entity selected = PunchHandler.targetOnRay(player, CombatConfig.GRAB_RANGE.get(), e -> e instanceof LivingEntity);
        if (!(selected instanceof LivingEntity target) || target == player || target.level() != player.level()) return false;
        if (!CombatTargets.legal(player, selected, target)) return false;
        if (target instanceof Player other && (!player.server.isPvpAllowed() || !player.canHarmPlayer(other))) return false;
        if (!DerivedActions.reserve(player)) return false;
        try {
            // This is the first node's ordinary attack permission event, before control or ending time stop.
            if (!CommonHooks.onPlayerAttackTarget(player, target) || !validActor(player) || !target.isAlive() || target.isRemoved()
                    || target.level() != player.level() || !first.matches(player, TimeStopManager.sourceId(player))) return false;
        if (!GrabPull.reachable(target, GrabPull.anchor(player, target))) return false;
        var ownership = GrabOwnership.acquire(target);
        if (ownership == null) return false;
        StunManager.ControlLease lease = null;
        Grab grab = null;
        try {
            lease = StunManager.hold(target);
            if (lease == null || !TimeStopManager.endForGrab(player, first.source)) return false;
            // Begin control after thaw without restoring the pre-grab drift or changing gravity/collisions.
            var motion = target.getDeltaMovement(); target.setDeltaMovement(0, motion.y, 0);
            grab = new Grab(player, target, first.source, token, lease, ownership);
            ACTIVE.put(player.getUUID(), grab);
            emit(grab, TimeStopGrabEvent.Stage.BEGIN, 0, "");
            step(grab);
            return true;
        } catch (RuntimeException | Error error) {
            if (grab != null) end(grab, false, "exception");
            throw error;
        } finally {
            if (grab == null) {
                if (lease != null) lease.close();
                ownership.close();
            }
        }
        } finally { DerivedActions.release(player); }
    }
    private static boolean valid(Grab g) {
        return validActor(g.player) && g.player.level().dimension().equals(g.dimension) && g.target.level() == g.player.level()
                && g.target.isAlive() && !g.target.isRemoved() && !g.target.isSpectator()
                && g.actorStart.distanceToSqr(g.player.position()) <= 64 && g.targetStart.distanceToSqr(g.target.position()) <= 64;
    }

    /** Only this exact scheduled damage may pass the actor's temporary action gate. */
    public static boolean permitsDamage(DamageSource source, Entity target) {
        HitScope scope = HIT.get();
        return scope != null && scope.source == source && scope.grab.target == target
                && ACTIVE.get(scope.grab.player.getUUID()) == scope.grab && validActor(scope.grab.player);
    }
    public static boolean consumeAttackPermit(Entity actor, Entity target) {
        HitScope scope = HIT.get();
        if (scope == null || !scope.attackPermit || scope.grab.player != actor || scope.grab.target != target) return false;
        scope.attackPermit = false;
        return true;
    }
    private static void step(Grab grab) {
        if (ACTIVE.get(grab.player.getUUID()) != grab || grab.processing) return;
        grab.processing = true;
        try {
        if (!valid(grab)) { end(grab, false, "invalid_participant"); return; }
        long now = ParryManager.clock(grab.player);
        if (now < grab.started) return;
        long age = now - grab.started;
        if (age < grab.timeline.pullTicks() && !GrabPull.step(grab.target, grab.grip, grab.timeline.pullTicks() - (int)age)) {
            end(grab, false, "pull_obstructed"); return;
        }
        int next = grab.hitIndex + 1;
        if (next > grab.count) return;
        if (age >= grab.timeline.windupAt(next) && grab.windupIndex < next) {
            grab.windupIndex = next;
            NeoForge.EVENT_BUS.post(new TimeStopGrabEvent(grab.player, grab.target, grab.token, grab.started,
                    TimeStopGrabEvent.Stage.WINDUP, next, 0, "", grab.timeline.windupTicks()));
            if (ACTIVE.get(grab.player.getUUID()) != grab || !valid(grab)) return;
        }
        if (age < grab.timeline.hitAt(next)) return;
            int index = ++grab.hitIndex; // Reserve before externally supplied events/hurt can re-enter.
            boolean last = index == grab.count;
            DamageSource source = last ? CombatDamageSources.grab(grab.player) : CombatDamageSources.grabHeld(grab.player);
            var hitPosition = grab.target.position();
            float before = grab.target.getHealth();
            boolean accepted = false;
            SpareDamage.Origin spare = null;
            HitScope previous = HIT.get();
            HitScope scope = new HitScope(grab, source);
            scope.attackPermit = index > 1; // First permission was already consumed before control began.
            HIT.set(scope);
            try {
                if ((index == 1 || CommonHooks.onPlayerAttackTarget(grab.player, grab.target)) && valid(grab)) {
                    if (dev.combatprototype.defense.DerivedSkillInput.sneakHeld(grab.player))
                        spare = new SpareDamage.Origin(grab.player, grab.defenseSource, grab.token, SpareDamage.Skill.GRAB);
                    accepted = SpareDamage.hurt(grab.target, grab.target, source, grab.damage, spare);
                }
            } finally { if (previous == null) HIT.remove(); else HIT.set(previous); }
            // A lethal third hit may already have run the normal death cleanup. Its real hit still
            // produces exactly this one knockback-only burst at the captured impact position.
            if (last && accepted && !grab.target.isAlive() && validActor(grab.player) && grab.player.level().dimension().equals(grab.dimension)
                    && ACTIVE.get(grab.player.getUUID()) != grab)
                BreakRanks.afterFinalHit(grab.player, grab.target, hitPosition);
            if (ACTIVE.get(grab.player.getUUID()) != grab) return;
            float loss = Math.max(0, before - grab.target.getHealth());
            CombatDiagnostics.log("grab hit token={} index={} target={} before={} after={} accepted={}", grab.token, index, grab.target.getType(), before, grab.target.getHealth(), accepted);
            emit(grab, TimeStopGrabEvent.Stage.HIT, loss, "");
            if (ACTIVE.get(grab.player.getUUID()) != grab) return;
            if (!valid(grab)) { end(grab, false, "invalid_after_hit"); return; }
            if (last) {
                // Refresh while the owned lease still exists, so final external knockback is not erased by stun-start drift clearing.
                StunManager.stun(grab.target, grab.finalStun);
                grab.control.close();
                if (accepted) PunchHandler.applyGrabFinalKnockback(grab.player, grab.target, source, spare);
                end(grab, true, "completed");
                // The grab actor's action gate must be released before normal permission events
                // for the bystanders. This does not grant a general bypass during the combo.
                if (accepted) BreakRanks.afterFinalHit(grab.player, grab.target, hitPosition);
            }
        } finally { grab.processing = false; }
    }
    private static GrabStatePayload payload(Grab g, TimeStopGrabEvent.Stage stage, String reason) {
        return new GrabStatePayload(g.player.getId(), g.player.getUUID(), g.target.getId(), g.target.getUUID(), g.dimension.location(),
                g.token, g.started, (byte) stage.ordinal(), g.hitIndex, reason);
    }
    private static void emit(Grab g, TimeStopGrabEvent.Stage stage, float loss, String reason) {
        ParryEligibilityHistory.observe(g.player);
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(g.player, payload(g, stage, reason));
        NeoForge.EVENT_BUS.post(new TimeStopGrabEvent(g.player, g.target, g.token, g.started, stage, g.hitIndex, loss, reason, g.timeline.windupTicks()));
    }
    private static void end(Grab grab, boolean completed, String reason) {
        if (!ACTIVE.remove(grab.player.getUUID(), grab)) return;
        grab.ownership.close();
        grab.control.close();
        emit(grab, completed ? TimeStopGrabEvent.Stage.END : TimeStopGrabEvent.Stage.CANCEL, 0, reason);
    }
    private static void cancelFor(Entity entity, String reason) {
        Pending pending = PENDING.get(entity.getUUID());
        if (pending != null && pending.tap.player == entity) PENDING.remove(entity.getUUID(), pending);
        for (Grab grab : new ArrayList<>(ACTIVE.values()))
            if (grab.player == entity || grab.target == entity) end(grab, false, reason);
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ServerTickEvent.Post event) {
        long now = System.nanoTime();
        for (Pending pending : new ArrayList<>(PENDING.values())) {
            ServerPlayer player = pending.tap.player;
            if (!validPending(pending)) {
                PENDING.remove(player.getUUID(), pending);
            } else if (pending.tap.released() && !pending.tap.inWindow(now) && !pending.expirationQueued) {
                pending.expirationQueued = true;
                DerivedInputReceipt.enqueueExpiration(player.server, nanos -> {
                    pending.expirationQueued = false;
                    if (PENDING.get(player.getUUID()) == pending) processPending(player, nanos);
                });
            }
        }
        for (Grab grab : new ArrayList<>(ACTIVE.values())) step(grab);
    }
    /** Server-thread integration seam for an already validated monotonic receipt clock. Never exposed in a client payload. */
    public static void processPending(ServerPlayer player, long serverReceiptNanos) {
        if (!player.server.isSameThread()) return;
        Pending pending = PENDING.get(player.getUUID());
        if (pending == null || pending.tap.player != player) return;
        if (!validPending(pending)) { PENDING.remove(player.getUUID(), pending); return; }
        if (pending.tap.released() && !pending.tap.inWindow(serverReceiptNanos)) {
            PENDING.remove(player.getUUID(), pending);
            AttackWindup.ordinary(player, pending.tap.sequence, pending.targetId);
        }
    }
    @SubscribeEvent public static void tracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer watcher)) return;
        Grab g = ACTIVE.get(event.getTarget().getUUID());
        if (g != null && g.player == event.getTarget()) PacketDistributor.sendToPlayer(watcher, payload(g, TimeStopGrabEvent.Stage.BEGIN, "tracking"));
    }
    @SubscribeEvent public static void left(EntityLeaveLevelEvent e) { cancelFor(e.getEntity(), "removed"); }
    @SubscribeEvent public static void teleported(EntityTeleportEvent e) { cancelFor(e.getEntity(), "teleported"); }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent e) { if (!e.isCanceled()) cancelFor(e.getEntity(), "death"); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { cancelFor(e.getEntity(), "logout"); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { cancelFor(e.getEntity(), "dimension"); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone e) { cancelFor(e.getOriginal(), "clone"); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent e) { cancelFor(e.getEntity(), "mode"); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) {
        PENDING.clear();
        for (Grab grab : new ArrayList<>(ACTIVE.values())) end(grab, false, "server_stop");
        HIT.remove();
    }
    private TimeStopGrabManager() {}
}
