package dev.combatprototype.attack;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.control.EntityFreezeManager;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.level.ExplosionKnockbackEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/** Only a punch-attributed flight can turn an actual collision with a block side into stun. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class KnockbackWallCollision {
    public record MoveSample(Vec3 position, AABB box, Vec3 effectiveMovement) {}
    private static final class Launch {
        final UUID source;
        final ServerPlayer attacker;
        final LivingEntity target;
        final ResourceKey<Level> dimension;
        final Vec3 direction;
        final SpareDamage.Origin spare;
        long lastTick, activeAge;
        final float wallDamage;
        boolean frozen;
        Launch(ServerPlayer attacker, LivingEntity target, ResourceKey<Level> dimension, long startedTick, Vec3 direction, SpareDamage.Origin spare,float wallDamage) {
            this.wallDamage=wallDamage;
            this.attacker = attacker; this.source = attacker.getUUID(); this.target = target; this.dimension = dimension; this.lastTick = startedTick; this.direction = direction;
            this.spare = spare;
            frozen = EntityFreezeManager.isFrozen(target);
        }
        void advance(long now) {
            if (now > lastTick && !frozen) activeAge = Math.min(Long.MAX_VALUE / 2, activeAge + now - lastTick);
            lastTick = now;
            frozen = EntityFreezeManager.isFrozen(target);
        }
    }
    private static final Map<UUID, Launch> LAUNCHES = new HashMap<>();
    private static final ThreadLocal<LivingKnockBackEvent> OWNED_EXTENSION=new ThreadLocal<>();
    /** Only this exact bonus event extends the current manual punch; nested foreign pushes still invalidate it. */
    public static void extendPunchFlight(LivingKnockBackEvent event,Runnable post){
        var previous=OWNED_EXTENSION.get();OWNED_EXTENSION.set(event);
        try{post.run();}finally{if(previous==null)OWNED_EXTENSION.remove();else OWNED_EXTENSION.set(previous);}
    }
    private static final double EPSILON = 1.0E-5;
    private static final double PROBE = 0.02;

    /** Account for the interval before a freeze/thaw transition using its previous clock state. */
    public static void freezeClockChanged(Entity entity) {
        Launch launch = LAUNCHES.get(entity.getUUID());
        if (launch != null && launch.target == entity) launch.advance(entity.level().getGameTime());
    }

    public static void track(ServerPlayer source, LivingEntity target) {
        track(source, target, null);
    }

    public static void track(ServerPlayer source, LivingEntity target, SpareDamage.Origin spare) {
        track(source,target,spare,PveDamage.snapshot(source).wall());
    }
    public static void track(ServerPlayer source, LivingEntity target, SpareDamage.Origin spare,float wallDamage) {
        clear(target);
        Vec3 velocity = target.getDeltaMovement().multiply(1, 0, 1);
        if (target.level().isClientSide || !target.isAlive() || !Double.isFinite(velocity.lengthSqr())
                || velocity.horizontalDistance() < CombatConfig.WALL_MIN_SPEED.get()) return;
        LAUNCHES.put(target.getUUID(), new Launch(source, target, target.level().dimension(), target.level().getGameTime(), velocity.normalize(), spare,wallDamage));
    }
    public static boolean isTracked(Entity target) { return !target.level().isClientSide && LAUNCHES.containsKey(target.getUUID()); }
    public static void clear(Entity target) { if (!target.level().isClientSide) LAUNCHES.remove(target.getUUID()); }

    /** An opaque cancellation of this exact flight. A later launch, even from the same player, survives. */
    public static Runnable cancellationFor(Entity target) {
        Launch launch = target.level().isClientSide ? null : LAUNCHES.get(target.getUUID());
        return () -> {
            if (launch != null && launch.target == target) LAUNCHES.remove(target.getUUID(), launch);
        };
    }

    public static void afterMove(Entity entity, MoverType type, Vec3 attempted, AABB beforeBox, Vec3 beforePos) {
        if (entity.level().isClientSide || !(entity instanceof LivingEntity living)) return;
        Launch launch = LAUNCHES.get(entity.getUUID());
        if (launch == null) return;
        launch.advance(entity.level().getGameTime());
        if (EntityFreezeManager.isFrozen(entity)) return;
        if (launch.target != entity || !entity.level().dimension().equals(launch.dimension) || !living.isAlive()
                || entity.noPhysics || launch.activeAge > CombatConfig.PUNCH_TRACK_TICKS.get()) { clear(entity); return; }
        if (type != MoverType.SELF && type != MoverType.PLAYER) { clear(entity); return; }
        if (!Double.isFinite(attempted.lengthSqr()) || attempted.horizontalDistanceSqr() < 1.0E-10) return;
        if (attempted.x * launch.direction.x + attempted.z * launch.direction.z <= 0.0) { clear(entity); return; }
        Vec3 moved = entity.position().subtract(beforePos);
        boolean blockedX = Math.abs(attempted.x - moved.x) > EPSILON;
        boolean blockedZ = Math.abs(attempted.z - moved.z) > EPSILON;
        if (!blockedX && !blockedZ) return;
        AABB resolved = beforeBox.move(moved);
        Vec3 surfaceX=blockedX?blockSide(entity,resolved,attempted.x,0):null;
        Vec3 surfaceZ=blockedZ?blockSide(entity,resolved,0,attempted.z):null;
        double hitX=surfaceX==null?0:attempted.x, hitZ=surfaceZ==null?0:attempted.z;
        double normalSpeed = Math.hypot(hitX, hitZ);
        if (normalSpeed == 0) return; // Entity collision, border or landing alone is not a block side impact.
        clear(entity); // Consume before control callbacks, including low-speed impacts.
        if (normalSpeed < CombatConfig.WALL_MIN_SPEED.get()) return;
        // The ordinary 5-point follow-up must not be swallowed by the initial 10-point hit's cooldown.
        // Its dedicated vanilla damage tag leaves armor, other sources, invulnerability and events intact.
        if (launch.attacker.isAlive() && !launch.attacker.isRemoved() && launch.attacker.level() == living.level())
        {
            Vec3 point=Math.abs(hitX)>=Math.abs(hitZ)?surfaceX:surfaceZ;
            float normalYaw=(float)Math.toDegrees(Math.atan2(Math.signum(hitX),-Math.signum(hitZ)));
            ContactCue.emit(launch.attacker,living,ContactCue.Kind.WALL,point,normalYaw,false);
            SpareDamage.hurt(living, living, CombatDamageSources.wall(launch.attacker),
                    launch.wallDamage, launch.spare);
        }
        if (living.isAlive()) StunManager.stun(living, CombatConfig.WALL_STUN_TICKS.get());
    }

    private static Vec3 blockSide(Entity entity, AABB box, double x, double z) {
        AABB probe = box.expandTowards(Math.signum(x) * PROBE, 0, Math.signum(z) * PROBE).deflate(EPSILON);
        for (var shape : entity.level().getBlockCollisions(entity, probe)) {
            for (AABB block : shape.toAabbs()) {
                if (Math.min(box.maxY, block.maxY) - Math.max(box.minY, block.minY) <= EPSILON) continue;
                double y=(Math.min(box.maxY,block.maxY)+Math.max(box.minY,block.minY))*.5;
                if (x != 0 && Math.min(box.maxZ, block.maxZ) - Math.max(box.minZ, block.minZ) > EPSILON) {
                    double gap = x > 0 ? block.minX - box.maxX : box.minX - block.maxX;
                    if (gap >= -EPSILON && gap <= EPSILON) return new Vec3(x>0?block.minX:block.maxX,y,(Math.min(box.maxZ,block.maxZ)+Math.max(box.minZ,block.minZ))*.5);
                }
                if (z != 0 && Math.min(box.maxX, block.maxX) - Math.max(box.minX, block.minX) > EPSILON) {
                    double gap = z > 0 ? block.minZ - box.maxZ : box.minZ - block.maxZ;
                    if (gap >= -EPSILON && gap <= EPSILON) return new Vec3((Math.min(box.maxX,block.maxX)+Math.max(box.minX,block.minX))*.5,y,z>0?block.minZ:block.maxZ);
                }
            }
        }
        return null;
    }

    private static void tick(Entity entity) {
        if (entity.level().isClientSide) return;
        Launch launch = LAUNCHES.get(entity.getUUID());
        if (launch != null) launch.advance(entity.level().getGameTime());
        if (launch != null && (launch.target != entity || !entity.isAlive() || entity.isRemoved() || entity.isPassenger()
                || !entity.level().dimension().equals(launch.dimension)
                || launch.activeAge > CombatConfig.PUNCH_TRACK_TICKS.get()
                || !EntityFreezeManager.isFrozen(entity) && entity.getDeltaMovement().horizontalDistance() < CombatConfig.WALL_MIN_SPEED.get() * 0.25)) clear(entity);
    }
    @SubscribeEvent public static void entityTick(EntityTickEvent.Post event) { tick(event.getEntity()); }
    @SubscribeEvent public static void playerTick(PlayerTickEvent.Post event) { tick(event.getEntity()); }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void teleport(EntityTeleportEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void death(LivingDeathEvent event) { clear(event.getEntity()); clearSource(event.getEntity().getUUID()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { clear(event.getEntity()); clearSource(event.getEntity().getUUID()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { LAUNCHES.clear(); }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void unrelatedKnockback(LivingKnockBackEvent event) {
        if(OWNED_EXTENSION.get()==event)return;
        if (event.getStrength() > 0 && (FistKnockback.ignoresResistance(event.getEntity())
                || event.getEntity().getAttributeValue(Attributes.KNOCKBACK_RESISTANCE) < 1.0)) clear(event.getEntity());
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void explosionKnockback(ExplosionKnockbackEvent event) {
        if (event.getKnockbackVelocity().lengthSqr() > 1.0E-10) clear(event.getAffectedEntity());
    }
    private static void clearSource(UUID source) { LAUNCHES.values().removeIf(launch -> launch.source.equals(source)); }
    private KnockbackWallCollision() {}
}
