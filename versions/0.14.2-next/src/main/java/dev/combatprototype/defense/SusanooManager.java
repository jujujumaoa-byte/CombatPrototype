package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.aim.CombatFacing;
import dev.combatprototype.network.CombatFacingPayload;
import dev.combatprototype.attack.CombatDamageSources;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.AmaterasuVisualPayload;
import dev.combatprototype.network.AmaterasuVisualPayload.Phase;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.network.DerivedSkillStatePayload;
import dev.combatprototype.network.DerivedSkillSync;
import dev.combatprototype.state.ChargeKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.LargeFireball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ExplosionKnockbackEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class SusanooManager {
    public static final int HOLD_TICKS = 120;
    public static final float AMATERASU_NORMAL = 40;
    public static final int FIRE_PRESS_TICKS = 10;
    private static final int GUARD_FADE_TICKS = 14;
    private static final int ARM_END_TICKS = DerivedSkillStatePayload.ARM_RETRACT_TICKS + DerivedSkillStatePayload.ARM_FADE_TICKS;
    private static final int TURN_WINDOW = 4;
    private static final float TURN_DEGREES = 50;
    private static final String FIREBALL_MARKER = "combatprototype:susanoo_fireball";
    private static final Map<UUID, Grab> GRABS = new HashMap<>();
    private static final Map<UUID, Arm> ARMS = new HashMap<>();
    private static final Map<UUID, Guard> GUARDS = new HashMap<>();
    private static final Map<UUID, Grab> FIREBALLS = new HashMap<>();
    private static final ThreadLocal<Hit> HIT = new ThreadLocal<>();
    private static final ThreadLocal<EntityTeleportEvent> MOVEMENT = new ThreadLocal<>();
    public static Predicate<Entity> clientActive = ignored -> false;

    private static final class Arm {
        final UUID id = UUID.randomUUID();
        final ServerPlayer caster;
        final ServerLevel level;
        final long start;
        Vec3 endpoint;
        CombatFacingPayload facing;
        long retraction = -1;
        int gripWidth256; // Presentation only: zero is an open-hand miss.

        Arm(ServerPlayer caster) {
            this.caster = caster;
            level = caster.serverLevel();
            start = ParryManager.clock(caster);
            Vec3 eye = caster.getEyePosition();
            Vec3 end = eye.add(CombatAim.look(caster).scale(6));
            endpoint = level.clip(new net.minecraft.world.level.ClipContext(eye, end,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, caster)).getLocation();
        }

        DerivedSkillStatePayload snapshot() {
            boolean extending = retraction < 0;
            return new DerivedSkillStatePayload(extending ? DerivedSkillStatePayload.SUSANOO_ARM_EXTEND
                    : DerivedSkillStatePayload.SUSANOO_ARM_RETRACT, true, id, caster.getUUID(), level.dimension().location(),
                    endpoint, extending ? 0 : gripWidth256, start, extending ? start + HOLD_TICKS + ARM_END_TICKS : retraction + ARM_END_TICKS);
        }
    }

    private static final class Hit {
        final Grab grab;
        final DamageSource source;
        boolean available = true;
        Hit(Grab grab, DamageSource source) { this.grab = grab; this.source = source; }
    }

    private static final class Guard {
        final UUID id = UUID.randomUUID();
        final ServerPlayer player;
        final ServerLevel level;
        final long start, end;
        final boolean postGrab;
        final float reduction;
        int hits;

        Guard(ServerPlayer player, long start, boolean postGrab) {
            this.player = player;
            this.level = player.serverLevel();
            this.start = start;
            this.postGrab = postGrab;
            end = start + (postGrab ? CombatConfig.SUSANOO_POST_GUARD_TICKS.get() : HOLD_TICKS);
            hits = postGrab ? CombatConfig.SUSANOO_POST_GUARD_HITS.get() : 3;
            reduction = postGrab ? CombatConfig.SUSANOO_POST_GUARD_REDUCTION.get().floatValue() : 0.5F;
        }

        boolean valid() {
            return player.isAlive() && !player.isRemoved() && player.level() == level;
        }
    }

    private static final class Grab {
        final Arm arm;
        final ServerPlayer player;
        final ServerLevel level;
        final CombatTargets.Target target;
        final ItemStack sword;
        final int slot;
        final boolean stop;
        final long trigger, start, end;
        final GrabOwnership owner;
        final StunManager.ControlLease control;
        final float yawOffset;
        final float[] turns = new float[TURN_WINDOW];
        float lastYaw;
        int turnIndex, impacts;
        boolean armed = true, triggerReleased, terminal, force;
        long fireToken, fireAt;
        LargeFireball fireball;
        Grab(Arm arm, CombatTargets.Target target, boolean stop, long trigger, long start,
             GrabOwnership owner, StunManager.ControlLease control) {
            this.arm = arm; player = arm.caster; this.target = target; this.stop = stop; this.trigger = trigger; this.start = start;
            this.owner = owner; this.control = control; level = player.serverLevel(); end = start + HOLD_TICKS;
            sword = player.getMainHandItem(); slot = player.getInventory().selected; lastYaw = player.getYRot();
            yawOffset = CombatAim.yaw(player) - lastYaw;
        }
        boolean valid() {
            return canAct(player) && player.level() == level && player.getInventory().selected == slot && player.getMainHandItem() == sword
                    && WeaponClassifier.classify(sword) == ChargeKind.SWORD && target.core().distanceToSqr(player) <= 64
                    && !EntityFreezeManager.isFrozen(target.core())
                    && CombatTargets.legal(player, target.struck(), target.core());
        }
    }

    public static boolean isActorActive(Entity player) {
        if (player.level().isClientSide) return clientActive.test(player);
        var grab = GRABS.get(player.getUUID());
        return grab != null && grab.player == player;
    }

    private static boolean canAct(ServerPlayer player) {
        return ChargeControl.validPosture(player) && !player.isRemoved() && !StunManager.isStunned(player)
                && !EntityFreezeManager.isFrozen(player) && player.containerMenu == player.inventoryMenu;
    }

    static boolean start(ServerPlayer player, UUID defense, boolean stop, long trigger) {
        if (!canAct(player) || CombatStatus.hasActionSession(player) || WeaponClassifier.classify(player.getMainHandItem()) != ChargeKind.SWORD)
            return false;
        if (stop ? !defense.equals(TimeStopManager.sourceId(player)) : !isPhaseSource(player, defense)) return false;
        var arm = new Arm(player);
        ARMS.put(player.getUUID(), arm);
        DerivedSkillSync.nearby(player, arm.snapshot());
        try {
            return grab(arm, defense, stop, trigger);
        } finally {
            if (!GRABS.containsKey(player.getUUID())) retract(arm);
            // A rejected phase grab still ends phase and starts the existing guard, but does not count as a grab.
            if (!stop && EvasiveEffects.endPhase(player, defense, false)) beginGuard(player, false);
        }
    }

    private static boolean isPhaseSource(ServerPlayer player, UUID defense) {
        var phase = EvasiveEffects.snapshot(player);
        return phase != null && phase.outcome() == ParryOutcome.PHASE && defense.equals(phase.source());
    }

    private static boolean grab(Arm arm, UUID defense, boolean stop, long trigger) {
        ServerPlayer player = arm.caster;
        var target = DerivedTargets.aimedBody(player, 6);
        if (target == null || !DerivedPermission.allowed(player, target)) return false;
        if (EntityFreezeManager.sources(target.core()).stream().anyMatch(source -> !stop || !defense.equals(source))) return false;
        Vec3 desired = anchor(player, target.core(), CombatAim.yaw(player));
        Vec3 from = target.core().position();
        if (SafeDodge.destination(target.core(), from, desired.subtract(from)).distanceToSqr(desired) > 1.0E-8) return false;
        var movement = GrabOwnership.acquire(target.core());
        if (movement == null) return false;
        StunManager.ControlLease control = null;
        Grab committed = null;
        try {
            if (!canAct(player) || WeaponClassifier.classify(player.getMainHandItem()) != ChargeKind.SWORD
                    || !CombatTargets.legal(player, target.struck(), target.core())) return false;
            // The real grab contact has passed target, path and ownership checks. Resolve defense
            // before moving or restraining the victim (and before thaw invalidates their counter window).
            if (target.core() instanceof ServerPlayer defender && ParryManager.interceptLive(defender, CombatDamageSources.susanoo(player))) return false;
            if (stop) {
                if (!TimeStopManager.endForGrab(player, defense, target.core(), () -> move(target.core(), desired, null))) return false;
            } else if (!isPhaseSource(player, defense) || EntityFreezeManager.isFrozen(target.core()) || !move(target.core(), desired, null)) {
                return false;
            }
            control = StunManager.holdWithFreeLook(target.core());
            if (control == null || !stop && !EvasiveEffects.endPhase(player, defense, true)) return false;
            ChargeManager.cancel(player);
            movement.suspendGravity();
            committed = new Grab(arm, target, stop, trigger, ParryManager.clock(player), movement, control);
            GRABS.put(player.getUUID(), committed);
            arm.facing = CombatFacing.begin(player, CombatAim.current(player), 9);
            beginGuard(player, false);
            arm.gripWidth256 = Math.clamp(Math.round(target.core().getBbWidth()*256),1,4096);
            sendGrab(committed, true);
            hurt(committed, 10);
            if (!target.core().isAlive()) end(committed);
            return true;
        } catch (RuntimeException | Error error) {
            if (committed != null) finish(committed, false);
            throw error;
        } finally {
            if (committed == null) {
                try { movement.close(); }
                finally { if (control != null) control.close(); }
            }
        }
    }

    private static Vec3 anchor(ServerPlayer player, LivingEntity target, float direction) {
        double yaw = Math.toRadians(direction);
        return new Vec3(player.getX() - 4 * Math.sin(yaw), target.getY(), player.getZ() + 4 * Math.cos(yaw));
    }

    private static boolean move(LivingEntity target, Vec3 to, Grab grab) {
        var level = target.level();
        var from = target.position();
        if (from.distanceToSqr(to) < 1.0E-10) return true;
        var event = new EntityTeleportEvent(target, to.x, to.y, to.z);
        var previous = MOVEMENT.get();
        if (grab != null && grab.target.core() == target && GRABS.get(grab.player.getUUID()) == grab) MOVEMENT.set(event);
        try {
            if (NeoForge.EVENT_BUS.post(event).isCanceled() || !event.getTarget().equals(to)) return false;
        } finally {
            if (previous == null) MOVEMENT.remove(); else MOVEMENT.set(previous);
        }
        if (!target.isAlive() || target.isRemoved() || target.level() != level || !target.position().equals(from)
                || EntityFreezeManager.isFrozen(target)
                || SafeDodge.destination(target, from, to.subtract(from)).distanceToSqr(to) > 1.0E-8) return false;
        if (target instanceof ServerPlayer player) EvasiveEffects.moveInternally(player, to, true);
        else target.setPos(to);
        return target.position().distanceToSqr(to) < 1.0E-6;
    }
    public static boolean permitsMovement(EntityTeleportEvent event) {
        return MOVEMENT.get() == event;
    }

    static void fireInput(ServerPlayer player, long token, byte action) {
        var grab = GRABS.get(player.getUUID());
        if (grab == null || grab.player != player || grab.terminal) return;
        if (!grab.stop && token == grab.trigger && action != DerivedSkillInputPayload.PRESS) {
            grab.triggerReleased = true;
            return;
        }
        if (action == DerivedSkillInputPayload.PRESS && grab.triggerReleased && grab.fireToken == 0) {
            grab.fireToken = token;
            grab.fireAt = ParryManager.clock(player) + FIRE_PRESS_TICKS;
            if (grab.stop) amaterasuCue(grab, Phase.CHARGE, FIRE_PRESS_TICKS, grab.target.core().position());
        } else if (action != DerivedSkillInputPayload.PRESS && token == grab.fireToken) {
            grab.fireToken = 0;
            if (grab.stop) amaterasuCue(grab, Phase.ABORT, 4, grab.target.core().position());
        }
    }

    public static void chargeRelease(ServerPlayer player, long token) {
        var grab = GRABS.get(player.getUUID());
        if (grab != null && grab.player == player && grab.stop && token == grab.trigger) grab.triggerReleased = true;
    }

    private static boolean hurt(Grab grab, float amount) {
        return hurt(grab, amount, CombatDamageSources.susanoo(grab.player));
    }
    private static boolean hurt(Grab grab, float amount, DamageSource source) {
        if (!grab.valid() || GRABS.get(grab.player.getUUID()) != grab || !DerivedPermission.allowed(grab.player, grab.target)) return false;
        var target = grab.target.core();
        float before = target.getHealth(), absorbed = target.getAbsorptionAmount();
        var previous = HIT.get();
        HIT.set(new Hit(grab, source));
        try {
            return grab.target.struck().hurt(source, amount)
                    && (target.getHealth() < before || target.getAbsorptionAmount() < absorbed);
        } finally {
            if (previous == null) HIT.remove(); else HIT.set(previous);
        }
    }
    public static boolean permitsDamage(DamageSource source, Entity target) {
        var hit = HIT.get();
        if (hit == null || !hit.available || hit.source != source || hit.grab.target.core() != target
                || GRABS.get(hit.grab.player.getUUID()) != hit.grab || !hit.grab.valid()) return false;
        hit.available = false;
        return true;
    }
    public static boolean permitsProjectile(Entity projectile, Entity actor) {
        var grab = FIREBALLS.get(projectile.getUUID());
        return grab != null && grab.player == actor && grab.fireball == projectile
                && GRABS.get(actor.getUUID()) == grab && grab.valid();
    }

    private static void step(Grab grab, long now) {
        if (!grab.valid() || now >= grab.end) { end(grab); return; }
        grab.owner.stopFall();
        if (grab.fireball != null) {
            if (grab.fireball.isRemoved()) end(grab);
            return;
        }
        if (grab.fireToken != 0 && now >= grab.fireAt) { fire(grab); return; }
        var core = grab.target.core();
        float yaw = grab.player.getYRot();
        Vec3 from = core.position(), requested = anchor(grab.player, core, yaw + grab.yawOffset).subtract(from);
        grab.turns[grab.turnIndex++ % TURN_WINDOW] = Mth.wrapDegrees(yaw - grab.lastYaw);
        grab.lastYaw = yaw;
        float turn = 0;
        for (float delta : grab.turns) turn += delta;
        var swept = SafeDodge.sweep(core, from, requested);
        boolean wall = requested.horizontalDistanceSqr() > 1.0E-8 && swept.limit() < 1 && solidSide(core, requested, swept.limit());
        if (!move(core, swept.destination(), grab)) { end(grab); return; }
        if (!wall) { grab.armed = true; return; }
        if (!grab.armed || Math.abs(turn) < TURN_DEGREES || swept.destination().distanceToSqr(from) < 1.0E-8) return;
        grab.armed = false;
        java.util.Arrays.fill(grab.turns, 0);
        if (!hurt(grab, 5)) return;
        ++grab.impacts;
        var wallCue=new SusanooWallEvent(grab.player,core,grab.arm.id,grab.impacts,requested.normalize());
        if (grab.impacts >= (grab.stop ? 3 : 1)) {
            if (core.isAlive()) StunManager.stun(core, grab.stop ? 40 : 20);
            end(grab);
        }
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(wallCue);
    }

    private static boolean solidSide(LivingEntity target, Vec3 motion, double limit) {
        var box = target.getBoundingBox();
        for (var shape : target.level().getBlockCollisions(target, box.expandTowards(motion).inflate(1.0E-7)))
            for (var block : shape.toAabbs())
                if (SafeDodge.collisionFraction(box, motion, block) <= limit + 1.0E-6) return true;
        return false;
    }

    private static void fire(Grab grab) {
        grab.terminal = true;
        if (grab.stop) {
            var victim = grab.target.core();
            Vec3 atImpact = victim.position();
            boolean accepted = false;
            var source = CombatDamageSources.susanoo(grab.player);
            try (var hit = dev.combatprototype.attack.CombatHitScope.open(victim, source, true)) {
                if (grab.valid() && DerivedPermission.allowed(grab.player, grab.target) && !DefenseProtection.immuneTo(victim, source)
                        && !(victim instanceof ServerPlayer defender && ParryManager.interceptLive(defender, source))) {
                    accepted = hurt(grab, AMATERASU_NORMAL, source) && !hit.wasDefended();
                }
                if (accepted && !hit.wasLethal() && victim.isAlive() && DerivedPermission.allowed(grab.player, grab.target)) {
                    var target = ForcedHealthDamage.resolve(grab.target.struck());
                    if (target != null && target.core() == victim) {
                        grab.force = true;
                        try { ForcedHealthDamage.finishAmaterasu(grab.player, target, source, hit); }
                        finally { grab.force = false; }
                    }
                }
            } finally {
                end(grab);
            }
            Phase phase = accepted ? Phase.IGNITE : Phase.ABORT;
            int duration = accepted ? (victim.isAlive() ? 15 : 8) : 4;
            amaterasuCue(grab, phase, duration, atImpact);
            return;
        }
        Vec3 from = grab.player.getEyePosition();
        Vec3 direction = grab.target.core().getBoundingBox().getCenter().subtract(from).normalize();
        if (direction.lengthSqr() < 1.0E-8) { end(grab); return; }
        var fireball = new LargeFireball(grab.level, grab.player, direction, 1);
        fireball.setPos(from.add(direction.scale(0.8)));
        fireball.getPersistentData().putUUID(FIREBALL_MARKER, grab.arm.id);
        FIREBALLS.put(fireball.getUUID(), grab);
        grab.fireball = fireball;
        if (!grab.level.addFreshEntity(fireball)) end(grab);
    }

    private static void amaterasuCue(Grab grab, Phase phase, int ticks, Vec3 feet) {
        var target = grab.target.core();
        new AmaterasuVisualPayload(grab.arm.id, grab.level.dimension().location(), target.getUUID(), target.getId(),
                phase, ticks, feet, target.getBbWidth(), target.getBbHeight()).sendNearby(grab.level, grab.player);
    }

    public static boolean permitsAmaterasu(ServerPlayer player, LivingEntity target) {
        var grab = GRABS.get(player.getUUID());
        return grab != null && grab.player == player && grab.target.core() == target && grab.force && grab.valid();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void impact(ProjectileImpactEvent event) {
        if (!(event.getProjectile() instanceof LargeFireball ball) || !ball.getPersistentData().hasUUID(FIREBALL_MARKER)) return;
        event.setCanceled(true);
        var grab = FIREBALLS.get(ball.getUUID());
        if (grab == null || grab.fireball != ball || !grab.valid()) { ball.discard(); return; }
        try {
            Vec3 center = event.getRayTraceResult().getLocation();
            var permissions = new java.util.IdentityHashMap<Entity, Boolean>();
            grab.level.explode(ball, grab.level.damageSources().explosion(ball, grab.player), new ExplosionDamageCalculator() {
                private boolean allowed(Entity entity) {
                    return permissions.computeIfAbsent(entity, candidate -> candidate instanceof LivingEntity living
                            && CombatTargets.legal(grab.player, candidate, living)
                            && Explosion.getSeenPercent(center, candidate) > 0
                            && DerivedPermission.allowed(grab.player, new CombatTargets.Target(candidate, living)));
                }
                @Override public boolean shouldDamageEntity(Explosion explosion, Entity entity) {
                    return allowed(entity);
                }
                @Override public float getEntityDamageAmount(Explosion explosion, Entity entity) { return 10; }
                @Override public float getKnockbackMultiplier(Entity entity) {
                    return allowed(entity) ? 1 : 0;
                }
            }, center, 1, false, Level.ExplosionInteraction.NONE);
        } finally { end(grab); }
    }

    private static void beginGuard(ServerPlayer player, boolean postGrab) {
        var guard = new Guard(player, ParryManager.clock(player), postGrab);
        var prior = GUARDS.put(player.getUUID(), guard);
        if (prior != null) sendGuard(prior, false);
        sendGuard(guard, true);
    }

    private static Guard activeGuard(Entity entity) {
        var guard = GUARDS.get(entity.getUUID());
        return guard != null && guard.player == entity && guard.valid() && ParryManager.clock(guard.player) < guard.end ? guard : null;
    }

    public static boolean shieldsKnockback(Entity entity) {
        return activeGuard(entity) != null;
    }

    public static float reduceGuard(ServerPlayer player, DamageContainer damage, float amount) {
        var guard = activeGuard(player);
        if (guard == null || guard.hits <= 0 || !Float.isFinite(amount) || amount <= 0
                || ParryDamageRules.classify(player, damage.getSource()) != ParryDamageRules.Kind.DIRECT) return amount;

        float reduced = amount * (1 - guard.reduction);
        damage.setNewDamage(reduced);
        if (--guard.hits == 0 && guard.postGrab) {
            // Keep the last guarded hit's own impulse blocked while later hits use the normal rules.
            long now = ParryManager.clock(player);
            ParryImpactGuard.markGuardImpact(player, damage.getSource(), now);
            endGuard(guard, now, true);
        }
        return reduced;
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST) public static void knockback(LivingKnockBackEvent e) {
        if (shieldsKnockback(e.getEntity())) e.setCanceled(true);
    }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void blast(ExplosionKnockbackEvent e) {
        if (shieldsKnockback(e.getAffectedEntity())) e.setKnockbackVelocity(Vec3.ZERO);
    }

    private static DerivedSkillStatePayload grabSnapshot(Grab grab, boolean active) {
        var target = grab.target.core();
        Vec3 center = target.position().add(0, target.getBbHeight() * 0.60, 0);
        return new DerivedSkillStatePayload(DerivedSkillStatePayload.SUSANOO_GRAB, active, grab.arm.id, grab.player.getUUID(),
                grab.level.dimension().location(), center, target.getId(), grab.start, grab.end);
    }

    private static void sendGrab(Grab grab, boolean active) {
        DerivedSkillSync.nearby(grab.player, grabSnapshot(grab, active));
    }
    private static void sendGuard(Guard guard, boolean active) {
        DerivedSkillSync.nearby(guard.player, DerivedSkillStatePayload.SUSANOO_GUARD, active, guard.id, guard.start, guard.end);
    }
    private static void endGuard(Guard guard, long now, boolean fade) {
        if (!GUARDS.remove(guard.player.getUUID(), guard)) return;
        sendGuard(guard, false);
        if (fade && guard.postGrab && guard.valid()) {
            long start = Math.min(now, guard.end);
            DerivedSkillSync.nearby(guard.player, DerivedSkillStatePayload.SUSANOO_GUARD_FADE, true,
                    guard.id, start, start + GUARD_FADE_TICKS);
        }
    }

    private static void end(Grab grab) {
        finish(grab, true);
    }

    private static void finish(Grab grab, boolean postGuard) {
        if (!GRABS.remove(grab.player.getUUID(), grab)) return;
        try {
            grab.owner.close();
        } finally {
            grab.control.close();
            if (grab.fireball != null) {
                FIREBALLS.remove(grab.fireball.getUUID(), grab);
                grab.fireball.discard();
            }
        }
        sendGrab(grab, false);
        var target = grab.target.core();
        if (target.level() == grab.level)
            grab.arm.endpoint = target.position().add(0, target.getBbHeight() * 0.60, 0);
        retract(grab.arm);
        if (postGuard && grab.player.isAlive() && !grab.player.isRemoved() && grab.player.level() == grab.level)
            beginGuard(grab.player, true);
        if (grab.stop && grab.fireToken != 0 && !grab.terminal)
            amaterasuCue(grab, Phase.ABORT, 4, target.position());
    }

    private static void retract(Arm arm) {
        if (ARMS.get(arm.caster.getUUID()) != arm || arm.retraction >= 0) return;
        CombatFacing.end(arm.caster, arm.facing);
        if (!arm.caster.isAlive() || arm.caster.isRemoved() || arm.caster.level() != arm.level) {
            ARMS.remove(arm.caster.getUUID(), arm);
            return;
        }
        arm.retraction = Math.max(ParryManager.clock(arm.caster), arm.start + DerivedSkillStatePayload.ARM_EXTEND_TICKS);
        DerivedSkillSync.nearby(arm.caster, arm.snapshot());
    }

    /** The arm's render lifetime is independent of the live grab action. */
    public static DerivedSkillStatePayload armSnapshot(ServerPlayer player) {
        var arm = ARMS.get(player.getUUID());
        return arm != null && arm.caster == player && arm.level == player.level() ? arm.snapshot() : null;
    }

    private static void clear(Entity entity) {
        for (var grab : new ArrayList<>(GRABS.values())) {
            if (grab.player == entity) finish(grab, false);
            else if (grab.target.core() == entity) end(grab);
        }
        var guard = GUARDS.get(entity.getUUID());
        if (guard != null && guard.player == entity) endGuard(guard, ParryManager.clock(guard.player), false);
        var arm = ARMS.get(entity.getUUID());
        if (arm != null && arm.caster == entity) ARMS.remove(entity.getUUID(), arm);
    }

    @SubscribeEvent
    public static void tracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer viewer) || !(event.getTarget() instanceof ServerPlayer player)) return;
        var arm = ARMS.get(player.getUUID());
        if (arm != null && arm.caster == player && arm.level == player.level()) DerivedSkillSync.send(viewer, arm.snapshot());
        var grab = GRABS.get(player.getUUID());
        if (grab != null && grab.player == player && grab.level == player.level() && ParryManager.clock(player) < grab.end) {
            DerivedSkillSync.send(viewer, grabSnapshot(grab, true));
        }
        var guard = activeGuard(player);
        if (guard != null) {
            DerivedSkillSync.send(viewer, DerivedSkillSync.snapshot(player, DerivedSkillStatePayload.SUSANOO_GUARD, true,
                    guard.id, guard.start, guard.end));
        }
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        long now = e.getServer().overworld().getGameTime();
        ARMS.values().removeIf(arm -> arm.caster.isRemoved() || arm.caster.level() != arm.level
                || arm.retraction >= 0 && now >= arm.retraction + ARM_END_TICKS);
        for (var grab : new ArrayList<>(GRABS.values())) {
            try { step(grab, now); }
            catch (RuntimeException | Error error) { finish(grab, false); throw error; }
        }
        for (var guard : new ArrayList<>(GUARDS.values())) {
            if (!guard.valid()) endGuard(guard, now, false);
            else if (now >= guard.end) endGuard(guard, now, true);
        }
    }
    @SubscribeEvent public static void join(EntityJoinLevelEvent e) {
        if (!e.getLevel().isClientSide && e.getEntity() instanceof LargeFireball ball && ball.getPersistentData().hasUUID(FIREBALL_MARKER)) {
            var grab = FIREBALLS.get(ball.getUUID());
            if (grab == null || grab.fireball != ball) { e.setCanceled(true); ball.discard(); }
        }
    }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e) { if (!e.getLevel().isClientSide) clear(e.getEntity()); }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void death(LivingDeathEvent e) { if (!e.isCanceled()) clear(e.getEntity()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { clear(e.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { clear(e.getEntity()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) {
        for (var grab : new ArrayList<>(GRABS.values())) finish(grab, false);
        GUARDS.clear();
        ARMS.clear();
        FIREBALLS.clear();
    }
    private SusanooManager() {}
}
