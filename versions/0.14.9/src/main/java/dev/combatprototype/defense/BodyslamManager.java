package dev.combatprototype.defense;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.CombatDamageSources;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.TrialProfiles;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import dev.combatprototype.network.BodyslamStatePayload;
import dev.combatprototype.network.DimensionCutInputPayload;
import dev.combatprototype.ultimate.BodyslamTimeline;
import dev.combatprototype.ultimate.BodyslamTimeline.Branch;
import dev.combatprototype.ultimate.BodyslamTimeline.Phase;
import dev.combatprototype.ultimate.UltimateCooldown;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** One independently owned ultimate. Input and rendering never settle damage. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class BodyslamManager {
    private static final Map<UUID, Cast> CASTS = new HashMap<>();
    private static final Map<UUID, Body> BODIES = new HashMap<>();
    private static final Map<UUID, Long> TOKENS = new HashMap<>();
    private static final ThreadLocal<Hit> HIT = new ThreadLocal<>();
    public static Predicate<Entity> clientActor = ignored -> false;
    public static Predicate<Entity> clientLow = ignored -> false;
    public static Predicate<Entity> clientControlled = ignored -> false;

    private static final class Cast {
        final UUID id = UUID.randomUUID(), stop;
        final ServerPlayer player;
        final ServerLevel level;
        final long token, start, epoch;
        final int slot;
        final BodyslamTimeline timing;
        dev.combatprototype.attack.PveDamage.Snapshot stats;
        long heartbeat, released = -1, phaseStart, postureEnds;
        int sequence;
        Branch branch = Branch.NONE;
        Phase phase = Phase.CHARGING;
        Vec3 base, ground, forward, right, gripStart, approach, plant, landing, launch, missStart, missEnd;
        boolean hasFloor;
        float yaw;
        CombatAim.Direction aim;
        double peak, tossHeight, normalLift;
        boolean grabbed, hitHead, settled, superAttached, superSource;
        Body body;
        GrabOwnership casterMotion;

        Cast(ServerPlayer player, long token, UUID stop, long now) {
            this.player = player; this.token = token; this.stop = stop; level = player.serverLevel();
            epoch = ParryClockSync.epoch(player);
            slot = player.getInventory().selected;
            timing = TrialProfiles.fastSlam() ? BodyslamTimeline.B : BodyslamTimeline.A;
            start = phaseStart = heartbeat = now;
            base = ground = player.position();
            yaw = player.getYRot();
        }
    }

    private static final class Body {
        final Cast cast;
        final CombatTargets.Target selected;
        final GrabOwnership motion;
        final StunManager.ControlLease hold;
        final Vec3 originalPosition;
        final EntityDimensions upright;
        boolean low;
        StunManager.ControlLease landingStun;

        Body(Cast cast, CombatTargets.Target selected, GrabOwnership motion, StunManager.ControlLease hold) {
            this.cast = cast; this.selected = selected; this.motion = motion; this.hold = hold;
            var entity = entity();
            originalPosition = entity.position();
            upright = entity.getDimensions(entity.getPose());
        }
        LivingEntity entity() { return selected.core(); }
    }

    private static final class Hit {
        final Cast cast;
        final LivingEntity target;
        final DamageSource source;
        boolean unused = true;
        Hit(Cast cast, LivingEntity target, DamageSource source) { this.cast = cast; this.target = target; this.source = source; }
    }

    public static boolean isBusy(ServerPlayer p) { return current(p) != null; }
    static LivingEntity heldTarget(ServerPlayer p) {
        var c = current(p);
        return c == null || c.body == null || c.settled ? null : c.body.entity();
    }
    private static Cast current(Entity entity) {
        Cast cast = CASTS.get(entity.getUUID());
        return cast != null && cast.player == entity ? cast : null;
    }
    private static Body body(Entity entity) {
        Body body = BODIES.get(entity.getUUID());
        return body != null && body.entity() == entity ? body : null;
    }
    public static boolean isActorActive(Entity entity) {
        if (entity.level().isClientSide) return clientActor.test(entity);
        Cast cast = current(entity);
        return cast != null && cast.released >= 0 && cast.casterMotion != null;
    }
    public static boolean controlsMotion(Entity entity) {
        if (entity.level().isClientSide) return clientControlled.test(entity);
        Body body = body(entity);
        Cast cast = current(entity);
        return cast != null && cast.released >= 0 && cast.casterMotion != null || body != null && !body.cast.settled;
    }
    static boolean isSuperImpact(DamageSource source, LivingEntity target) {
        var hit = HIT.get();
        return hit != null && hit.source == source && hit.target == target && hit.cast.settled && hit.cast.branch == Branch.SUPER;
    }
    public static boolean permitsDamage(DamageSource source, LivingEntity target) {
        var hit = HIT.get();
        return hit != null && hit.unused && hit.source == source && hit.target == target && consume(hit);
    }
    public static boolean consumeForcedHit(ServerPlayer player, LivingEntity target) {
        var hit = HIT.get();
        return hit != null && hit.unused && hit.source == null && hit.cast.settled && hit.cast.branch == Branch.SUPER && hit.cast.player == player && hit.target == target && consume(hit);
    }
    private static boolean consume(Hit hit) {
        if (current(hit.cast.player) != hit.cast) return false;
        hit.unused = false;
        return true;
    }
    public static BodyslamStatePayload snapshot(ServerPlayer player) {
        var cast = current(player);
        return cast == null ? null : snapshot(cast, cast.phase);
    }

    public static void handle(ServerPlayer p, DimensionCutInputPayload input) {
        if (input.token() <= 0 || input.action() < DimensionCutInputPayload.START || input.action() > DimensionCutInputPayload.KEEP_ALIVE) return;
        var cast = current(p);
        boolean clockValid = (!ParryClockSync.ready(p) || input.clockEpoch() == ParryClockSync.epoch(p))
                && (input.clockEpoch() == 0 || input.clockEpoch() == ParryClockSync.epoch(p))
                && ParryClockSync.doubleTapTick(p, input.clockEpoch(), input.clientTick(), ParryManager.clock(p)).isPresent();
        if (!clockValid) {
            if (cast != null && cast.token == input.token() && cast.released < 0) finish(cast);
            return;
        }
        switch (input.action()) {
            case DimensionCutInputPayload.START -> start(p, input.token());
            case DimensionCutInputPayload.RELEASE -> release(p, input.token());
            case DimensionCutInputPayload.CANCEL -> { if (cast != null && cast.token == input.token() && cast.released < 0) finish(cast); }
            case DimensionCutInputPayload.KEEP_ALIVE -> keepAlive(p, input.token());
            default -> { }
        }
    }

    public static boolean start(ServerPlayer p, long token) {
        if (token <= TOKENS.getOrDefault(p.getUUID(), 0L)) return false;
        TOKENS.put(p.getUUID(), token);
        if (current(p) != null || !freeToCharge(p) || !p.isShiftKeyDown()
                || UltimateCooldown.remaining(p, UltimateCooldown.Kind.BODYSLAM) > 0) {
            UltimateCooldown.sync(p);
            return false;
        }
        var stop = TimeStopManager.sourceId(p);
        if (stop == null) return false;
        var cast = new Cast(p, token, stop, ParryManager.clock(p));
        CASTS.put(p.getUUID(), cast);
        publish(cast);
        return true;
    }

    private static boolean freeToCharge(ServerPlayer p) {
        return ChargeControl.validPosture(p) && !p.isRemoved() && p.isAlive() && !p.isUsingItem() && p.getMainHandItem().isEmpty()
                && p.containerMenu == p.inventoryMenu && !CombatStatus.blocksActions(p) && !StunManager.isStunned(p)
                && !AttackWindup.pending(p) && !ChargeManager.isCharging(p) && DimensionCutManager.snapshot(p) == null;
    }
    private static boolean validCharge(Cast cast) {
        return cast.player.level() == cast.level && cast.player.getInventory().selected == cast.slot && freeToCharge(cast.player)
                && cast.epoch == ParryClockSync.epoch(cast.player) && cast.stop.equals(TimeStopManager.sourceId(cast.player));
    }
    public static void keepAlive(ServerPlayer p, long token) {
        var cast = current(p);
        if (cast != null && cast.token == token && cast.released < 0) cast.heartbeat = ParryManager.clock(p);
    }

    public static boolean release(ServerPlayer p, long token) {
        var cast = current(p);
        if (cast == null || cast.token != token || cast.released >= 0) return false;
        long now = ParryManager.clock(p);
        if (!validCharge(cast) || now - cast.heartbeat >= 30
                || BodyslamTimeline.release(cast.start, now) == Branch.NONE) { finish(cast); return false; }
        cast.casterMotion = GrabOwnership.acquire(p);
        if (cast.casterMotion == null || !TimeStopManager.beginBodyslamLeadIn(p, cast.stop, cast.id, cast.timing.grab)) {
            finish(cast);
            return false;
        }
        cast.stats=dev.combatprototype.attack.PveDamage.snapshot(p);
        cast.released = now;
        cast.branch = BodyslamTimeline.release(cast.start, now);
        cast.aim = CombatAim.current(p);
        cast.yaw = CombatAim.yaw(p);
        double yaw = Math.toRadians(cast.yaw);
        cast.forward = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
        cast.right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        cast.base = p.position();
        cast.approach = SafeDodge.destination(p, cast.base, cast.forward.scale(.72));
        Vec3 ground = BodyslamSpace.floor(p, cast.approach.add(cast.forward.scale(1.20)));
        cast.hasFloor = ground != null;
        cast.ground = ground == null ? cast.base : ground;
        cast.casterMotion.suspendGravity();
        stopMotion(p);
        ChargeManager.cancel(p);
        UltimateCooldown.start(p, UltimateCooldown.Kind.BODYSLAM);
        cast.phase = Phase.STARTUP;
        cast.phaseStart = now;
        publish(cast);
        BodyslamFocus.start(cast.id, p, cast.base, cast.yaw, now);
        return true;
    }

    private static void step(Cast c, long now) {
        if (c.released < 0) {
            if (!validCharge(c) || now - c.heartbeat >= 30) finish(c);
            else if (now - c.start >= BodyslamTimeline.FULL) change(c, Phase.STARTUP, c.start + BodyslamTimeline.FULL);
            return;
        }
        var p = c.player;
        if (!p.isAlive() || p.isRemoved() || p.hasDisconnected() || p.level() != c.level || p.isSpectator()
                || StunManager.isStunned(p) || EntityFreezeManager.isFrozen(p)) { finish(c); return; }
        long age = now - c.released;
        var timing = c.timing;
        if (age == timing.grab) catchTarget(c);
        if (current(p) != c) return;
        if (age >= timing.approach && age < timing.grab) {
            double t = BodyslamTimeline.smooth(BodyslamTimeline.progress(age, timing.approach, timing.grab));
            approach(c, c.base.lerp(c.approach, t));
        } else if (c.branch == Branch.MISS && c.casterMotion != null && timing == BodyslamTimeline.B) {
            double t = BodyslamTimeline.smooth(BodyslamTimeline.progress(age, timing.grab, timing.grab + 4));
            approach(c, c.missStart.lerp(c.missEnd, t));
        }
        if (c.body != null && !c.settled && !validTarget(c)) { finish(c); return; }
        if (age == timing.head && c.grabbed && !c.hitHead) {
            c.hitHead = true;
            if (!damage(c, c.body.selected, c.stats.grab())) { finish(c); return; }
            if (current(p) != c || !validTarget(c)) { finish(c); return; }
            lower(c.body);
        }
        if (age==timing.split && c.superAttached && c.body!=null) {
            c.superSource=TimeStopManager.commitSuperBranch(p,c.stop,c.id,c.body.entity(),timing);
            if (current(p)!=c) return;
            if (!c.superSource && c.superAttached) { finish(c); return; }
        }
        if (c.grabbed && !c.settled && age > timing.grab) {
            if (!advanceMotion(c, age)) { finish(c); return; }
            if (current(p) != c) return;
            if (age == timing.impact(c.branch)) impact(c, now);
        }
        if (current(p) != c) return;
        Phase next = timing.phase(c.branch, age);
        if (!timing.locksMotion(c.branch, next)) releaseCasterMotion(c);
        if (next == Phase.END) finish(c);
        else if (c.phase != next) change(c, next, now);
        else if (c.casterMotion != null && (next == Phase.GRAB || c.branch == Branch.MISS || c.grabbed && !c.settled)) publish(c);
    }

    private static void catchTarget(Cast c) {
        CombatAim.run(c.player, c.aim, () -> catchWithAim(c));
    }

    private static void catchWithAim(Cast c) {
        var p = c.player;
        var candidate = DerivedTargets.aimedBody(p, 6);
        // The theatrical step cannot extend the six-block selection range.
        if (!c.hasFloor || candidate == null || distanceToBody(c.base, p, candidate.core()) > 36
                || !DerivedPermission.allowed(p, candidate) || current(p) != c) { miss(c); return; }
        var target = candidate.core();
        if (EntityFreezeManager.sources(target).stream().anyMatch(id -> !id.equals(c.stop))) { miss(c); return; }
        Vec3 pull = new Vec3(c.ground.x, target.getY(), c.ground.z);
        if (!BodyslamSpace.canMove(target, target.getBoundingBox(), pull.subtract(target.position()))) { miss(c); return; }
        var motion = GrabOwnership.acquire(target);
        if (motion == null) { miss(c); return; }
        // The approach/grab is still derived, even when its eventual landing would be super.
        if (target instanceof ServerPlayer defender && ParryManager.interceptLive(defender, CombatDamageSources.bodyslam(p))) {
            motion.close(); finish(c); return;
        }
        approach(c, c.approach);
        c.plant = p.position();
        c.landing = SafeDodge.destination(p, c.plant, c.forward.scale(c.branch == Branch.SUPER ? .82 : .36));
        c.launch = SafeDodge.destination(p, c.plant, c.forward.scale(.23).add(c.right.scale(.12)));
        if (c.branch == Branch.SUPER) {
            var floor = BodyslamSpace.floor(p, c.landing.add(c.forward.scale(1.05)));
            if (floor != null) c.ground = floor;
        }
        c.grabbed = true;
        boolean superBranch = c.branch == Branch.SUPER;
        if (!(superBranch ? TimeStopManager.detachSuperGrip(p,c.stop,c.id,target,c.timing)
                : TimeStopManager.endBodyslamLeadIn(p, c.stop, c.id, true, false))) {
            motion.close();
            finish(c);
            return;
        }
        c.superAttached=superBranch;
        var hold = StunManager.hold(target);
        if (hold == null || current(p) != c) {
            motion.close();
            if (hold != null) hold.close();
            finish(c);
            return;
        }
        c.body = new Body(c, candidate, motion, hold);
        BODIES.put(target.getUUID(), c.body);
        motion.suspendGravity();
        c.gripStart = target.position();
        if (!damage(c, candidate, c.stats.grab())) { finish(c); return; }
        if (current(p) != c || !validTarget(c)) finish(c);
    }

    private static void miss(Cast c) {
        if (current(c.player) != c || c.branch == Branch.MISS) return;
        c.branch = Branch.MISS;
        c.missStart = c.player.position();
        c.missEnd = SafeDodge.destination(c.player, c.missStart, c.forward.scale(.18));
        TimeStopManager.endBodyslamLeadIn(c.player, c.stop, c.id, false, true);
        UltimateCooldown.miss(c.player);
    }

    private static boolean validTarget(Cast c) {
        return c.body != null && !EntityFreezeManager.isFrozen(c.body.entity())
                && CombatTargets.legal(c.player, c.body.selected.struck(), c.body.entity());
    }
    private static double distanceToBody(Vec3 anchor, ServerPlayer player, LivingEntity target) {
        Vec3 eye = anchor.add(0, player.getEyeHeight(), 0);
        var bounds = target.getBoundingBox();
        return eye.distanceToSqr(new Vec3(Math.clamp(eye.x, bounds.minX, bounds.maxX),
                Math.clamp(eye.y, bounds.minY, bounds.maxY), Math.clamp(eye.z, bounds.minZ, bounds.maxZ)));
    }
    private static void approach(Cast c, Vec3 point) {
        if (canMove(c.player, point)) move(c.player, point);
    }
    private static void lower(Body body) {
        if (body.low) return;
        body.low = true;
        body.entity().refreshDimensions();
    }

    private static Vec3 closeGrip(Cast c) {
        Vec3 close = c.plant.add(c.forward.scale(1.06));
        return new Vec3(close.x, c.gripStart.y, close.z);
    }

    private static boolean advanceMotion(Cast c, long age) {
        var target = c.body.entity();
        var timing = c.timing;
        Vec3 p = c.plant, t = c.ground;
        double length = c.body.upright.height();
        if (age < timing.head) {
            double t1 = BodyslamTimeline.smooth(BodyslamTimeline.progress(age, timing.grab,
                    timing.head - 3));
            t = c.gripStart.lerp(closeGrip(c), t1);
            p = c.plant.subtract(c.forward.scale(.15 * Math.sin(Math.PI * t1)));
        } else if (age < timing.split) {
            double u = BodyslamTimeline.smooth(BodyslamTimeline.progress(age, timing.head, timing.split));
            t = closeGrip(c).lerp(c.ground, u);
        } else if (c.branch == Branch.NORMAL) {
            double u = BodyslamTimeline.progress(age, timing.split, timing.normalImpact);
            if (timing == BodyslamTimeline.B) {
                if (age == timing.split) {
                    var actorBox = c.player.getBoundingBox().move(c.plant.subtract(c.player.position()));
                    var travel = c.landing.subtract(c.plant);
                    c.normalLift = Math.min(clearance(c.player, actorBox.expandTowards(travel), 1.08),
                            clearance(target, target.getBoundingBox().move(c.ground.subtract(target.position())), 1.08));
                }
                double arc = 4 * u * (1 - u) * c.normalLift;
                p = c.plant.lerp(c.landing, BodyslamTimeline.smooth(u)).add(0, arc, 0);
                t = c.ground.add(0, arc, 0);
            } else {
                p = c.plant.lerp(c.landing, BodyslamTimeline.smooth((u - .65) / .35));
            }
        } else if (c.branch == Branch.SUPER) {
            if (age < timing.shoulderEnd) {
                double u = BodyslamTimeline.smooth(BodyslamTimeline.progress(age, timing.split,
                        timing.shoulderEnd - 6));
                p = c.plant.lerp(c.launch, u);
                t = c.ground.lerp(shoulder(c, p, length), u);
            } else if (age < timing.tossEnd) {
                double u = BodyslamTimeline.progress(age, timing.shoulderEnd, timing.tossEnd);
                Vec3 shoulder = shoulder(c, c.launch, length);
                Vec3 caught = c.launch.add(c.forward.scale(0.88)).add(0, 0.39, 0);
                if (age == timing.shoulderEnd) {
                    var at = target.getBoundingBox().move(shoulder.subtract(target.position()));
                    c.tossHeight = clearance(target, at, 1.12);
                }
                p = c.launch.subtract(c.forward.scale(.13 * Math.sin(Math.PI * u)));
                t = shoulder.lerp(caught, BodyslamTimeline.smooth(u)).add(0, c.tossHeight * Math.sin(u * Math.PI), 0);
            } else {
                Vec3 embrace = c.forward.scale(.88).add(0, .39, 0);
                if (age == timing.tossEnd) {
                    var playerBox = c.player.getBoundingBox().move(c.launch.subtract(c.player.position()));
                    var travel = c.landing.subtract(c.launch);
                    var orbitClearance = playerBox.inflate(1.45, 0, 1.45).expandTowards(travel);
                    var targetBox = target.getBoundingBox().move(c.launch.add(embrace).subtract(target.position())).expandTowards(travel);
                    c.peak = Math.min(clearance(c.player, orbitClearance, 20), clearance(target, targetBox, 20));
                }
                double rise = BodyslamTimeline.progress(age, timing.tossEnd, timing.ascendEnd);
                double dive = BodyslamTimeline.progress(age, timing.rotateEnd, timing.superImpact);
                double height = c.peak * (1 - Math.pow(1 - rise, 2.2)) * (1 - dive * dive);
                Vec3 path = c.launch.lerp(c.landing, .62 * BodyslamTimeline.smooth(rise) + .38 * dive * dive);
                p = path.add(0, height, 0);
                Vec3 orbit = timing == BodyslamTimeline.A
                        ? embrace.yRot((float)-Math.toRadians(timing.spin(age))) : embrace;
                t = path.add(orbit).lerp(c.ground, dive * dive * dive).add(0, height, 0);
            }
        }
        return canMove(c.player, p) && canMove(target, t) && move(c.player, p) && move(target, t);
    }

    private static Vec3 shoulder(Cast c, Vec3 position, double length) {
        return position.add(c.right.scale(.46)).subtract(c.forward.scale(length * .45))
                .add(0, Math.max(1.02, c.player.getEyeHeight() - .27 - length * .15), 0);
    }

    private static double clearance(Entity entity, net.minecraft.world.phys.AABB box, double requested) {
        if (BodyslamSpace.canMove(entity, box, new Vec3(0, requested, 0))) return requested;
        double low = 0, high = requested;
        for (int step = 0; step < 10; step++) {
            double middle = (low + high) / 2;
            if (BodyslamSpace.canMove(entity, box, new Vec3(0, middle, 0))) low = middle;
            else high = middle;
        }
        return Math.max(0, low - 0.08);
    }
    private static boolean canMove(Entity entity, Vec3 position) {
        return BodyslamSpace.canMove(entity, entity.getBoundingBox(), position.subtract(entity.position()));
    }
    private static boolean move(LivingEntity entity, Vec3 to) {
        stopMotion(entity);
        if (entity.position().distanceToSqr(to) < 1.0E-10) return true;
        if (entity instanceof ServerPlayer player) EvasiveEffects.moveInternally(player, to, false);
        else entity.setPos(to);
        return entity.position().distanceToSqr(to) < 1.0E-6;
    }
    private static void stopMotion(LivingEntity entity) {
        entity.setDeltaMovement(Vec3.ZERO);
        entity.resetFallDistance();
    }

    private static boolean damage(Cast c, CombatTargets.Target picked, float amount) {
        return damage(c,picked,amount,0);
    }
    private static boolean damage(Cast c,CombatTargets.Target picked,float amount,float direct) {
        var old = HIT.get();
        DamageSource source = CombatDamageSources.bodyslam(c.player);
        if(direct>0 && (DefenseProtection.immuneTo(picked.core(),source) || picked.core() instanceof ServerPlayer defender && ParryManager.interceptLive(defender,source)))return false;
        HIT.set(new Hit(c, picked.core(), source));
        try (var contact = dev.combatprototype.attack.CombatHitScope.open(picked.core(), source, direct>0)) {
            picked.struck().hurt(source, amount);
            if (contact.wasDefended() || contact.wasLethal()) return false;
            if(direct>0 && picked.core().isAlive() && current(c.player)==c) {
                var resolved=ForcedHealthDamage.resolve(picked.struck());
                if(resolved!=null && resolved.core()==picked.core()) ForcedHealthDamage.finishMixed(c.player,resolved,source,contact,direct);
            }
            if (c.body != null && c.body.entity() == picked.core() && picked.core().isAlive()) stopMotion(picked.core());
            return true;
        }
        finally { if (old == null) HIT.remove(); else HIT.set(old); }
    }
    private static void impact(Cast c, long now) {
        if (c.settled || !validTarget(c)) return;
        c.settled = true;
        var p = c.player;
        var body = c.body;
        var target = body.entity();
        boolean superThrow = c.branch == Branch.SUPER;
        int victimStun = c.timing.stunned(c.branch);
        c.postureEnds = now + victimStun;
        var neighbors = DerivedTargets.sphere(p, c.ground, superThrow ? 8 : 6);
        boolean controlTarget=damage(c,body.selected,c.stats.landing(superThrow),superThrow?c.stats.landingDirect():0);
        if (controlTarget && body(target) == body && target.isAlive() && target.level() == c.level)
            body.landingStun = StunManager.holdFor(target, victimStun);
        body.hold.close();
        body.motion.close();
        for (var neighbor : neighbors) {
            if (current(p) != c || !p.isAlive()) break;
            if (neighbor.core() == target || !DerivedPermission.allowed(p, neighbor)) continue;
            if (damage(c, neighbor, c.stats.splash(superThrow)) && current(p) == c && neighbor.core().level() == c.level) StunManager.stun(neighbor.core(), superThrow ? 60 : 20);
        }
        if(c.superSource) TimeStopManager.endDimensionCut(p,c.stop,c.id);
    }

    private static void change(Cast c, Phase next, long now) {
        if (c.phase == next) return;
        if (!BodyslamTimeline.cinematic(next)) BodyslamFocus.stop(c.id);
        c.phase = next;
        c.phaseStart = now;
        publish(c);
    }
    private static BodyslamStatePayload snapshot(Cast c, Phase phase) {
        var target = c.body == null || body(c.body.entity()) != c.body || c.body.entity().level() != c.level
                ? null : c.body.entity();
        if (target != null && (!target.isAlive() || c.settled && c.body.landingStun == null)) target = null;
        return new BodyslamStatePayload(c.level.dimension().location(), c.player.getUUID(), c.id, c.sequence, c.token,
                c.timing, c.branch, phase, c.released < 0 ? c.start : c.released, c.phaseStart, ParryManager.clock(c.player),
                c.player.position(), target == null ? c.ground : target.position(), c.ground, c.yaw,
                target == null ? 0 : target.getId(), target == null ? BodyslamStatePayload.NONE : target.getUUID(), c.postureEnds);
    }
    private static void publish(Cast c) {
        c.sequence++;
        var packet = snapshot(c, c.phase);
        for (var viewer : c.level.players()) if (viewer == c.player || viewer.distanceToSqr(c.player) <= 96 * 96) send(viewer, packet);
    }
    private static void send(ServerPlayer viewer, BodyslamStatePayload packet) {
        if (viewer.connection != null && viewer.connection.getConnection().channel() != null && viewer.connection.hasChannel(BodyslamStatePayload.TYPE))
            PacketDistributor.sendToPlayer(viewer, packet);
    }
    public static void timeStopEnded(ServerPlayer p, UUID source, boolean deadline) {
        var c=current(p);
        if (c==null || !c.stop.equals(source)) return;
        if (c.superAttached && deadline && !c.superSource && c.grabbed) {
            // A normal pre-hit expired the original stop. Already-gripped bodies complete the old throw in normal time.
            c.superAttached=false; return;
        }
        if (c.released<0 || !c.grabbed && c.branch!=Branch.MISS || c.superAttached && !c.settled) finish(c);
    }
    private static void finish(Cast c) {
        if (!CASTS.remove(c.player.getUUID(), c)) return;
        BodyslamFocus.stop(c.id);
        if (c.released >= 0) TimeStopManager.endBodyslamLeadIn(c.player, c.stop, c.id, false, false);
        if (c.body != null && !c.settled) restore(c.body);
        releaseCasterMotion(c);
        change(c, Phase.END, ParryManager.clock(c.player));
    }
    private static void releaseCasterMotion(Cast c) {
        if (c.casterMotion == null) return;
        c.casterMotion.close();
        c.casterMotion = null;
        stopMotion(c.player);
    }
    private static void restore(Body b) {
        var target = b.entity();
        if (!BODIES.remove(target.getUUID(), b)) return;
        b.hold.close();
        if (b.landingStun != null) b.landingStun.close();
        b.motion.close();
        if (!b.low) return;
        if (target.isAlive() && target.level() == b.cast.level && !BodyslamSpace.clear(target, b.upright.makeBoundingBox(target.position()))
                && !EntityFreezeManager.isFrozen(target)) {
            var point = target.position().add(0, b.upright.height() * 0.5, 0);
            var search = net.minecraft.world.phys.shapes.Shapes.create(net.minecraft.world.phys.AABB.ofSize(point, 4, 3, 4));
            var spot = target.level().findFreePosition(target, search, point, b.upright.width(), b.upright.height(), b.upright.width())
                    .map(pos -> pos.add(0, -b.upright.height() * 0.5, 0)).orElse(b.originalPosition);
            if (BodyslamSpace.clear(target, b.upright.makeBoundingBox(spot))) move(target, spot);
        }
        target.refreshDimensions();
        if (b.cast.settled && target.isAlive() && target.level() == b.cast.level
                && b.cast.phase.ordinal() >= Phase.IMPACT.ordinal()) publish(b.cast);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void size(EntityEvent.Size event) {
        var entity = event.getEntity();
        if (!(entity instanceof LivingEntity)) return;
        var body = entity.level().isClientSide ? null : body(entity);
        if (!(entity.level().isClientSide ? clientLow.test(entity) : body != null && body.low)) return;
        var normal = event.getNewSize();
        float height = Math.min(normal.height(), Math.max(0.35F, normal.height() * 0.33F));
        event.setNewSize(EntityDimensions.scalable(Math.max(normal.width(), normal.height() * 0.62F), height));
    }
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void tick(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        for (var c : List.copyOf(CASTS.values())) {
            try { if (current(c.player) == c) step(c, now); }
            catch (RuntimeException error) { LogUtils.getLogger().error("Bodyslam {} failed", c.id, error); finish(c); }
        }
        BodyslamFocus.step();
        for (var b : List.copyOf(BODIES.values())) {
            if (!b.cast.settled) continue;
            int left = b.landingStun == null ? 0 : b.landingStun.remainingTicks();
            if (left == 0) restore(b);
            else if (b.cast.postureEnds != now + left) {
                b.cast.postureEnds = now + left;
                publish(b.cast);
            }
        }
    }
    private static void clear(Entity entity) {
        var cast = current(entity);
        if (cast != null) finish(cast);
        var body = body(entity);
        if (body != null) {
            if (body.cast.settled) restore(body); else finish(body.cast);
        }
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) { if (!event.isCanceled()) clear(event.getEntity()); }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) { if (!event.getLevel().isClientSide) clear(event.getEntity()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { clear(event.getEntity()); TOKENS.remove(event.getEntity().getUUID()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void teleport(EntityTeleportEvent event) {
        if (!event.getEntity().level().isClientSide && !EvasiveEffects.isInternalMovement(event.getEntity())) {
            if (controlsMotion(event.getEntity()) && !(event instanceof EntityTeleportEvent.TeleportCommand)
                    && !(event instanceof EntityTeleportEvent.SpreadPlayersCommand)) event.setCanceled(true);
            else clear(event.getEntity());
        }
    }
    @SubscribeEvent public static void mount(EntityMountEvent event) {
        if (event.isMounting() && controlsMotion(event.getEntityMounting())) event.setCanceled(true);
    }
    @SubscribeEvent public static void tracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer viewer)) return;
        var cast = current(event.getTarget());
        if (cast != null) send(viewer, snapshot(cast, cast.phase));
        var body = body(event.getTarget());
        if (body != null && body.cast != cast) send(viewer, snapshot(body.cast, body.cast.phase));
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        List.copyOf(CASTS.values()).forEach(BodyslamManager::finish);
        BodyslamFocus.clear();
        List.copyOf(BODIES.values()).forEach(BodyslamManager::restore);
        TOKENS.clear();
    }
    private BodyslamManager() {}
}
