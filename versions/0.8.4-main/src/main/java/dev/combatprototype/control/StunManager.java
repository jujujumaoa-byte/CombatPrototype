package dev.combatprototype.control;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.compatibility.EntityControlAdapter;
import dev.combatprototype.charge.ChargeManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * Temporary, server-owned standing stun. Only autonomous controls are blocked; entity ticks,
 * gravity, collision, incoming damage, death and networking continue normally.
 */
@EventBusSubscriber(modid = CombatMod.ID)
public final class StunManager {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<UUID, StunState> ACTIVE = new HashMap<>();
    private static final Map<ResourceLocation, EntityControlAdapter> ADAPTERS = new LinkedHashMap<>();
    private static final ThreadLocal<ControlLease> RECOVERING = new ThreadLocal<>();
    private static final Object TOO_MANY_SOURCES=new Object();

    /** Installed by the client network receiver. The common code never loads a client class. */
    public static Predicate<Entity> clientStunned = ignored -> false;
    /** Root networking publishes start, refresh, and end changes (remainingTicks is zero after end). */
    public static Consumer<LivingEntity> stateChanged = ignored -> {};
    /** Future time stop owns this independently; stun time pauses while that source is active. */
    public static Predicate<Entity> externallyFrozen = ignored -> false;

    private record AdapterBinding(ResourceLocation id, EntityControlAdapter adapter) {}

    private static final class StunState {
        final LivingEntity entity;
        final ResourceKey<Level> dimension;
        final float yaw;
        final float pitch;
        final float bodyYaw;
        final float headYaw;
        final List<AdapterBinding> adapters = new ArrayList<>();
        final Set<Object> holds = new HashSet<>();
        final Map<Object, Integer> timedHolds = new HashMap<>();
        int remaining;
        long lastTick;
        boolean freezePaused;

        StunState(LivingEntity entity, int ticks) {
            this.entity = entity;
            dimension = entity.level().dimension();
            yaw = entity.getYRot();
            pitch = entity.getXRot();
            bodyYaw = entity.yBodyRot;
            headYaw = entity.getYHeadRot();
            remaining = ticks;
            lastTick = entity.level().getGameTime();
            freezePaused = externallyFrozen.test(entity);
        }
    }

    public static void registerAdapter(ResourceLocation id, EntityControlAdapter adapter) {
        if (id == null || adapter == null) throw new IllegalArgumentException("Adapter ID and implementation are required");
        if (ADAPTERS.putIfAbsent(id, adapter) != null) throw new IllegalArgumentException("Duplicate stun adapter: " + id);
    }
    /** Existing states retain their own cleanup binding; removal affects later starts only. */
    public static void unregisterAdapter(ResourceLocation id) { ADAPTERS.remove(id); }

    public static void stun(LivingEntity entity, int ticks) {
        if (entity.level().isClientSide || ticks <= 0 || !entity.isAlive() || entity.isRemoved()) return;
        StunState old = state(entity);
        if (old != null) {
            old.remaining = Math.max(old.remaining, ticks);
            enforce(entity);
            stateChanged.accept(entity);
            return;
        }
        begin(entity, ticks, null);
    }

    /** An opaque control source. Closing it never clears another hold or an ordinary timed stun. */
    public static final class ControlLease implements AutoCloseable {
        private final StunState owned;
        private final Object key;
        private boolean closed;
        private ControlLease(StunState owned, Object key) { this.owned = owned; this.key = key; }
        @Override public void close() {
            if (closed) return;
            closed = true;
            StunState current = state(owned.entity);
            if (current != owned || !current.holds.remove(key)) return;
            current.timedHolds.remove(key);
            if (current.remaining <= 0 && current.holds.isEmpty()) cancel(current.entity);
            else stateChanged.accept(current.entity);
        }
    }

    public static ControlLease hold(LivingEntity entity) {
        if (entity.level().isClientSide || !entity.isAlive() || entity.isRemoved()) return null;
        Object key = new Object();
        StunState current = state(entity);
        if (current == null) current = begin(entity, 0, key);
        else {
            current.holds.add(key);
            enforce(entity);
            stateChanged.accept(entity);
        }
        return new ControlLease(current, key);
    }

    /** Independently cancellable timed source. Its clock pauses with the existing freeze clock. */
    public static ControlLease holdFor(LivingEntity entity, int ticks) {
        if (ticks <= 0) return null;
        ControlLease lease = hold(entity);
        if (lease == null) return null;
        lease.owned.timedHolds.put(lease.key, ticks);
        stateChanged.accept(entity);
        return lease;
    }

    /** Read-only ownership test: ordinary stun or any other lease continues to block recovery. */
    public static boolean onlyControl(LivingEntity entity, ControlLease lease) {
        StunState current=state(entity);
        return lease!=null&&!lease.closed&&current==lease.owned&&current.remaining<=0
                &&current.holds.size()==1&&current.holds.contains(lease.key);
    }
    public static Object sourceIdentity(ControlLease lease){return lease==null?null:lease.key;}
    /** Immutable evidence for historical eligibility; ordinary stun has its own non-lease token. */
    public static Set<Object> controlSources(LivingEntity entity){
        StunState current=state(entity);if(current==null)return Set.of();
        Set<Object> sources=new HashSet<>(current.holds);if(current.remaining>0)sources.add(current);
        if(sources.size()>32)return Set.of(TOO_MANY_SOURCES);
        return Set.copyOf(sources);
    }

    /** Synchronous provider transaction. Failure leaves the original lease and timer untouched. */
    public static <T> T recovering(ControlLease lease,Supplier<T> action) {
        ControlLease previous=RECOVERING.get();
        if(lease==null)return action.get();
        RECOVERING.set(lease);
        try{return action.get();}finally{if(previous==null)RECOVERING.remove();else RECOVERING.set(previous);}
    }

    private static StunState begin(LivingEntity entity, int ticks, Object hold) {
        // Wake and dismount before ownership is recorded; never use a sleeping/prone pose for stun.
        if (entity.isSleeping()) entity.stopSleeping();
        if (entity.isPassenger()) entity.stopRiding();
        StunState stun = new StunState(entity, ticks);
        if (hold != null) stun.holds.add(hold);
        ACTIVE.put(entity.getUUID(), stun);
        if (entity instanceof ServerPlayer player) ChargeManager.cancel(player);
        // Stop the pre-stun voluntary drift once. Later external knockback is not erased each tick.
        Vec3 velocity = entity.getDeltaMovement();
        entity.setDeltaMovement(0.0, velocity.y, 0.0);
        entity.hasImpulse = true;
        if (entity instanceof Mob mob) mob.getNavigation().stop();
        for (var entry : ADAPTERS.entrySet()) {
            AdapterBinding binding = null;
            try {
                if (entry.getValue().supports(entity)) {
                    binding = new AdapterBinding(entry.getKey(), entry.getValue());
                    stun.adapters.add(binding);
                    binding.adapter().onStunStarted(entity);
                }
            } catch (RuntimeException error) {
                LOGGER.error("Stun adapter {} failed during start for {}", entry.getKey(), entity.getType(), error);
                if (binding != null) {
                    stun.adapters.remove(binding);
                    try { binding.adapter().onStunEnded(entity); }
                    catch (RuntimeException cleanup) { LOGGER.error("Stun adapter {} start cleanup failed", binding.id(), cleanup); }
                }
            }
        }
        enforce(entity);
        stateChanged.accept(entity);
        return stun;
    }

    public static boolean isStunned(Entity entity) {
        if (entity.level().isClientSide) return clientStunned.test(entity);
        return entity instanceof LivingEntity living && state(living) != null && !onlyControl(living,RECOVERING.get());
    }

    public static int remainingTicks(LivingEntity entity) {
        if (entity.level().isClientSide) return isStunned(entity) ? 1 : 0;
        StunState stun = state(entity);
        if (stun == null) return 0;
        int remaining = Math.max(stun.remaining, stun.holds.isEmpty() ? 0 : 1);
        for (int ticks : stun.timedHolds.values()) remaining = Math.max(remaining, ticks);
        return remaining;
    }

    public static boolean hasControlLease(LivingEntity entity) {
        StunState stun = state(entity);
        return stun != null && !stun.holds.isEmpty();
    }

    private static StunState state(LivingEntity entity) {
        StunState stun = ACTIVE.get(entity.getUUID());
        if (stun == null || stun.entity != entity) return null;
        if (entity.isRemoved() || !entity.isAlive() || !entity.level().dimension().equals(stun.dimension)) {
            cancel(entity);
            return null;
        }
        long now = entity.level().getGameTime();
        if (now > stun.lastTick) {
            long elapsed = now - stun.lastTick;
            if (!stun.freezePaused) {
                stun.remaining = (int) Math.max(0L, (long) stun.remaining - elapsed);
                var it = stun.timedHolds.entrySet().iterator();
                while (it.hasNext()) {
                    var hold = it.next();
                    int left = (int) Math.max(0L, (long) hold.getValue() - elapsed);
                    if (left == 0) { stun.holds.remove(hold.getKey()); it.remove(); } else hold.setValue(left);
                }
            }
            stun.lastTick = now;
        } else if (now < stun.lastTick) {
            stun.lastTick = now;
        }
        stun.freezePaused = externallyFrozen.test(entity);
        if (stun.remaining <= 0 && stun.holds.isEmpty()) {
            cancel(entity);
            return null;
        }
        return stun;
    }
    /** Account for elapsed time using the prior state before switching the pause clock at this exact tick. */
    public static void freezeClockChanged(LivingEntity entity) { state(entity); }

    public static void cancel(Entity entity) {
        StunState stun = ACTIVE.get(entity.getUUID());
        if (stun == null || stun.entity != entity) return;
        ACTIVE.remove(entity.getUUID());
        for (AdapterBinding binding : stun.adapters) {
            try {
                binding.adapter().onStunEnded(stun.entity);
            } catch (RuntimeException error) {
                LOGGER.error("Stun adapter {} failed during end for {}", binding.id(), entity.getType(), error);
            }
        }
        // No AI flag, attributes, health, pose snapshot or old velocity is restored here.
        stateChanged.accept(stun.entity);
    }

    /** Keeps the server orientation fixed; the client receiver can mirror these angles for local players. */
    public static void lockRotation(LivingEntity entity) {
        StunState stun = ACTIVE.get(entity.getUUID());
        if (stun == null || stun.entity != entity) return;
        entity.setYRot(stun.yaw);
        entity.setXRot(stun.pitch);
        entity.setYBodyRot(stun.bodyYaw);
        entity.setYHeadRot(stun.headYaw);
        entity.yRotO = stun.yaw;
        entity.xRotO = stun.pitch;
        entity.yBodyRotO = stun.bodyYaw;
        entity.yHeadRotO = stun.headYaw;
    }

    /** Called before autonomous work and again after the tick, never cancels the entity tick itself. */
    public static void enforce(LivingEntity entity) {
        if (!isStunned(entity)) return;
        entity.setSprinting(false);
        entity.setJumping(false);
        entity.xxa = 0.0F;
        entity.yya = 0.0F;
        entity.zza = 0.0F;
        if (entity.isUsingItem()) entity.stopUsingItem();
        if (entity.isSwimming()) entity.setSwimming(false);
        if (entity instanceof Player player) {
            if (player.isFallFlying()) player.stopFallFlying();
            if (player.getAbilities().flying) {
                player.getAbilities().flying = false;
                player.onUpdateAbilities();
            }
        }
        if (entity.getPose() != Pose.STANDING
                && entity.level().noCollision(entity, entity.getDimensions(Pose.STANDING).makeBoundingBox(entity.position()))) {
            entity.setPose(Pose.STANDING);
        }
        lockRotation(entity);
    }

    private static void beforeTick(Entity entity) {
        if (entity instanceof LivingEntity living && isStunned(living)) enforce(living);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void entityPre(EntityTickEvent.Pre event) { beforeTick(event.getEntity()); }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void playerPre(PlayerTickEvent.Pre event) { beforeTick(event.getEntity()); }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void entityPost(EntityTickEvent.Post event) { beforeTick(event.getEntity()); }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void playerPost(PlayerTickEvent.Post event) { beforeTick(event.getEntity()); }

    @SubscribeEvent
    public static void serverTick(ServerTickEvent.Post event) {
        for (StunState snapshot : List.copyOf(ACTIVE.values())) {
            LivingEntity living = snapshot.entity;
            StunState current = state(living);
            if (current == null) continue;
            if (living.level().getGameTime() % 10 == 0) stateChanged.accept(living);
            for (AdapterBinding binding : List.copyOf(current.adapters)) {
                try {
                    binding.adapter().tickStunned(living);
                } catch (RuntimeException error) {
                    // Do not let a broken optional adapter crash the server or flood every future tick.
                    current.adapters.remove(binding);
                    LOGGER.error("Stun adapter {} disabled after tick failure for {}", binding.id(), living.getType(), error);
                    try { binding.adapter().onStunEnded(living); }
                    catch (RuntimeException endError) { LOGGER.error("Stun adapter {} cleanup also failed", binding.id(), endError); }
                }
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void stopDirectAttack(LivingIncomingDamageEvent event) {
        // Previously launched arrows/spells retain their independent physics and damage.
        if (event.getSource().getDirectEntity() instanceof LivingEntity attacker && isStunned(attacker)) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void stopNewProjectile(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide && !event.loadedFromDisk()
                && event.getEntity() instanceof Projectile projectile
                && projectile.getOwner() instanceof LivingEntity owner && isStunned(owner)) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void stopTeleport(EntityTeleportEvent event) {
        // Administrative teleports may deliberately rescue a stuck player; cancel stun rather than the command.
        if (event instanceof EntityTeleportEvent.TeleportCommand || event instanceof EntityTeleportEvent.SpreadPlayersCommand) {
            cancel(event.getEntity());
        } else if (isStunned(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void stopMount(EntityMountEvent event) {
        if (event.isMounting() && isStunned(event.getEntityMounting())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) { if (!event.isCanceled()) cancel(event.getEntity()); }

    @SubscribeEvent
    public static void leave(EntityLeaveLevelEvent event) { cancel(event.getEntity()); }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { cancel(event.getEntity()); }

    @SubscribeEvent
    public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { cancel(event.getEntity()); }

    @SubscribeEvent
    public static void clone(PlayerEvent.Clone event) { cancel(event.getOriginal()); cancel(event.getEntity()); }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        for (StunState stun : List.copyOf(ACTIVE.values())) cancel(stun.entity);
        ACTIVE.clear();
        RECOVERING.remove();
    }

    private StunManager() {}
}
