package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.mixin.ProjectileCollisionAccess;
import dev.combatprototype.mixin.ProjectileDodgeAccess;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.AbstractHurtingProjectile;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.ThrowableProjectile;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;

/** Extends the existing freeze leases to continuous flight; no separate queue of simulated hits. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class TimeStopFlight {
    private static final ThreadLocal<Entity> TICKING = new ThreadLocal<>();
    private static final ThreadLocal<Entity> PLACING = new ThreadLocal<>();

    public static boolean supported(Entity entity) { return entity instanceof Projectile || entity instanceof PrimedTnt; }

    public static void tick(Entity entity, Runnable vanilla) {
        if (!supported(entity) || !TimeStopManager.watchesFlight(entity)) { vanilla.run(); return; }
        if (freezeBeforeTravel(entity)) return;
        Entity previous = TICKING.get();
        TICKING.set(entity);
        try { vanilla.run(); }
        finally {
            if (previous == null) TICKING.remove(); else TICKING.set(previous);
        }
    }

    private static boolean freezeBeforeTravel(Entity entity) {
        Vec3 motion = entity.getDeltaMovement();
        if (entity instanceof PrimedTnt tnt) {
            Vec3 next = motion.add(0, -tnt.getGravity(), 0);
            if (TimeStopManager.firstFlightCrossing(tnt, tnt.position().add(next)) == null) return false;
            var box = tnt.getBoundingBox();
            Vec3 reachable = Entity.collideBoundingBox(tnt, next, box, tnt.level(),
                    tnt.level().getEntityCollisions(tnt, box.expandTowards(next)));
            var crossing = TimeStopManager.firstFlightCrossing(tnt, tnt.position().add(reachable));
            return crossing != null && crossing.freeze(tnt);
        }
        // These vanilla trajectories raycast their present velocity before applying gravity/drag.
        // Returning tridents, bobbers and rockets can change course in tick; use their real movement/impact hooks below.
        if (!(entity instanceof ThrowableProjectile || entity instanceof AbstractHurtingProjectile
                || entity instanceof AbstractArrow && !(entity instanceof ThrownTrident))
                || entity.noPhysics || entity instanceof AbstractArrow arrow && ((ProjectileDodgeAccess) arrow).combatprototype$inGround()) return false;
        Vec3 end = entity.position().add(motion);
        var crossing = TimeStopManager.firstFlightCrossing(entity, end);
        if (crossing == null) return false;
        var collider = (ProjectileCollisionAccess) entity;
        HitResult near = ProjectileUtil.getHitResultOnMoveVector(entity, collider::combatprototype$canHit);
        return (near.getType() == HitResult.Type.MISS || !before(entity, near, end, crossing.point())) && crossing.freeze(entity);
    }

    private static boolean before(Entity flight, HitResult hit, Vec3 end, Vec3 boundary) {
        return flight.position().distanceToSqr(hitPoint(flight, hit, end)) + 1.0E-8 < flight.position().distanceToSqr(boundary);
    }

    private static Vec3 hitPoint(Entity flight, HitResult hit, Vec3 end) {
        if (hit instanceof EntityHitResult struck) {
            // NeoForge's vanilla EntityHitResult can carry the target center, not the ray contact.
            var box = struck.getEntity().getBoundingBox().inflate(0.3);
            if (box.contains(flight.position())) return flight.position();
            return box.clip(flight.position(), end).orElse(hit.getLocation());
        }
        return hit.getLocation();
    }

    /** Fallback for actual movement where a projectile's tick changed its trajectory. */
    public static boolean positionStep(Entity entity, double x, double y, double z) {
        if (!supported(entity) || TICKING.get() != entity || PLACING.get() == entity || EntityFreezeManager.isFrozen(entity)) return false;
        var crossing = TimeStopManager.firstFlightCrossing(entity, new Vec3(x, y, z));
        return crossing != null && crossing.freeze(entity);
    }

    static void placeAtBoundary(Entity entity, Vec3 position) {
        Entity previous = PLACING.get();
        PLACING.set(entity);
        try { entity.setPos(position); }
        finally {
            if (previous == null) PLACING.remove(); else PLACING.set(previous);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void impact(ProjectileImpactEvent event) {
        if (blocksImpact(event.getProjectile(), event.getRayTraceResult())) event.setCanceled(true);
    }

    /** Also guards the standard projectile hit method when a subclass does not post NeoForge's event itself. */
    public static boolean blocksImpact(Projectile projectile, HitResult hit) {
        if (projectile.level().isClientSide) return false;
        if (EntityFreezeManager.isFrozen(projectile)) return true;
        if (hit.getType() == HitResult.Type.MISS || !TimeStopManager.watchesFlight(projectile)) return false;
        Vec3 end = hitPoint(projectile, hit, projectile.position().add(projectile.getDeltaMovement()));
        var crossing = TimeStopManager.firstFlightCrossing(projectile, end);
        return crossing != null && crossing.freeze(projectile);
    }

    private TimeStopFlight() {}
}
