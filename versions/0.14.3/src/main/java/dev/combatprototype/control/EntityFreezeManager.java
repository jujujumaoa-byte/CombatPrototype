package dev.combatprototype.control;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.compatibility.EntityFreezeAdapter;
import dev.combatprototype.defense.BodyslamFocus;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * Source-owned entity simulation freeze. World ticks, entity indexing/tracking, living hurt/death
 * and player connections remain operational. No NoAI, invulnerability or health/NBT rollback.
 */
@EventBusSubscriber(modid = CombatMod.ID)
public final class EntityFreezeManager {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<UUID, Frozen> ACTIVE = new HashMap<>();
    private static final Map<ResourceLocation, EntityFreezeAdapter> ADAPTERS = new LinkedHashMap<>();
    private static final ThreadLocal<IdentityHashMap<Entity, Integer>> ALLOWED_MOVEMENT = ThreadLocal.withInitial(IdentityHashMap::new);
    public static Predicate<Entity> clientFrozen = ignored -> false;
    /** Client-owned mirror enforces the authoritative clock/orientation without accessing server ACTIVE. */
    public static Consumer<Entity> clientEnforce = ignored -> {};
    /** Invoked on first freeze, source changes and final thaw; callers should query isFrozen/anchor. */
    public static Consumer<Entity> stateChanged = ignored -> {};

    private record Binding(ResourceLocation id, EntityFreezeAdapter adapter) {}
    private static final class Frozen {
        final Entity entity;
        final ResourceKey<Level> dimension;
        final Vec3 anchor, initialVelocity;
        final float yaw, pitch;
        final int tickCount;
        final float bodyYaw, headYaw;
        final Set<UUID> sources = new LinkedHashSet<>();
        final List<Binding> adapters = new ArrayList<>();
        Frozen(Entity entity) {
            this.entity = entity; dimension = entity.level().dimension();
            anchor = entity.position(); initialVelocity = entity.getDeltaMovement();
            yaw = entity.getYRot(); pitch = entity.getXRot(); tickCount = entity.tickCount;
            bodyYaw = entity instanceof LivingEntity living ? living.yBodyRot : yaw;
            headYaw = entity instanceof LivingEntity living ? living.getYHeadRot() : yaw;
        }
    }

    public static void registerAdapter(ResourceLocation id, EntityFreezeAdapter adapter) {
        if (id == null || adapter == null || ADAPTERS.putIfAbsent(id, adapter) != null)
            throw new IllegalArgumentException("Unique freeze adapter ID and implementation are required");
    }
    public static boolean addSource(Entity entity, UUID source) {
        if (source == null) throw new IllegalArgumentException("Freeze source is required");
        if (entity.level().isClientSide || entity.isRemoved() || !entity.isAlive()) return false;
        Frozen frozen = state(entity);
        if (frozen != null) {
            boolean added = frozen.sources.add(source);
            if (added) notifyChanged(entity);
            return added;
        }
        // A UUID reused by a replacement entity must not inherit or remove the old instance's state.
        Frozen previous = ACTIVE.get(entity.getUUID());
        if (previous != null) release(previous, false);
        frozen = new Frozen(entity);
        frozen.sources.add(source);
        ACTIVE.put(entity.getUUID(), frozen);
        // Remove active yaw/attack ownership before the frozen anchor is enforced. Otherwise
        // a two-tick slash can fight the freeze setter or keep sweeping during another owner's stop.
        if (entity instanceof ServerPlayer player) {
            ChargeManager.cancel(player);
            SwordSlashHandler.cancel(player);
        }
        if (entity instanceof LivingEntity living) {
            if (living.isUsingItem()) living.stopUsingItem();
            if (living instanceof Mob mob) mob.getNavigation().stop();
        }
        for (var entry : ADAPTERS.entrySet()) {
            try {
                if (entry.getValue().supports(entity)) {
                    Binding binding = new Binding(entry.getKey(), entry.getValue());
                    frozen.adapters.add(binding); binding.adapter.onFrozen(entity);
                }
            } catch (RuntimeException error) { LOGGER.error("Freeze adapter {} failed to start", entry.getKey(), error); }
        }
        enforce(entity);
        entity.hurtMarked = true;
        notifyChanged(entity);
        return true;
    }
    public static boolean removeSource(Entity entity, UUID source) {
        Frozen frozen = state(entity);
        if (frozen == null || !frozen.sources.remove(source)) return false;
        if (frozen.sources.isEmpty()) release(frozen, true); else notifyChanged(entity);
        return true;
    }
    public static boolean hasSource(Entity entity, UUID source) {
        Frozen frozen = state(entity); return frozen != null && frozen.sources.contains(source);
    }
    public static Set<UUID> sources(Entity entity) {
        Frozen frozen = state(entity); return frozen == null ? Set.of() : Set.copyOf(frozen.sources);
    }
    public static boolean isFrozen(Entity entity) {
        return entity.level().isClientSide ? clientFrozen.test(entity) : state(entity) != null;
    }
    public static Vec3 anchorPosition(Entity entity) { Frozen frozen = state(entity); return frozen == null ? entity.position() : frozen.anchor; }
    public static Vec3 initialVelocity(Entity entity) { Frozen frozen = state(entity); return frozen == null ? entity.getDeltaMovement() : frozen.initialVelocity; }
    public static float frozenYaw(Entity entity) {
        var gaze = BodyslamFocus.facing(entity);
        if (gaze != null) return gaze.yaw();
        Frozen frozen = state(entity); return frozen == null ? entity.getYRot() : frozen.yaw;
    }
    public static float frozenPitch(Entity entity) {
        var gaze = BodyslamFocus.facing(entity);
        if (gaze != null) return gaze.pitch();
        Frozen frozen = state(entity); return frozen == null ? entity.getXRot() : frozen.pitch;
    }
    public static int frozenTickCount(Entity entity) { Frozen frozen = state(entity); return frozen == null ? entity.tickCount : frozen.tickCount; }
    public static float frozenBodyYaw(Entity entity) {
        var gaze = BodyslamFocus.facing(entity);
        if (gaze != null) return gaze.yaw();
        Frozen frozen = state(entity);
        return frozen == null ? entity instanceof LivingEntity living ? living.yBodyRot : entity.getYRot() : frozen.bodyYaw;
    }
    public static float frozenHeadYaw(Entity entity) {
        var gaze = BodyslamFocus.facing(entity);
        if (gaze != null) return gaze.yaw();
        Frozen frozen = state(entity);
        return frozen == null ? entity instanceof LivingEntity living ? living.getYHeadRot() : entity.getYRot() : frozen.headYaw;
    }

    private static Frozen state(Entity entity) {
        Frozen frozen = ACTIVE.get(entity.getUUID());
        if (frozen == null || frozen.entity != entity) return null;
        if (entity.isRemoved() || !entity.isAlive() || entity.level().dimension() != frozen.dimension) {
            release(frozen, false); return null;
        }
        return frozen;
    }
    public static void clear(Entity entity) {
        Frozen frozen = ACTIVE.get(entity.getUUID());
        if (frozen != null && frozen.entity == entity)
            release(frozen, !entity.isRemoved() && entity.isAlive() && entity.level().dimension() == frozen.dimension);
    }
    private static void release(Frozen frozen, boolean resume) {
        if (ACTIVE.get(frozen.entity.getUUID()) != frozen) return;
        ACTIVE.remove(frozen.entity.getUUID());
        for (Binding binding : frozen.adapters) {
            try { binding.adapter.onThawed(frozen.entity); }
            catch (RuntimeException error) { LOGGER.error("Freeze adapter {} cleanup failed", binding.id, error); }
        }
        // Velocity was held without simulation, not overwritten by zero every tick. Any genuine
        // external knockback/write during freeze is the new deferred velocity, never replaced by an old snapshot.
        if (resume) { frozen.entity.hasImpulse = true; frozen.entity.hurtMarked = true; }
        notifyChanged(frozen.entity);
    }
    private static void notifyChanged(Entity entity) {
        try { stateChanged.accept(entity); }
        catch (RuntimeException error) { LOGGER.error("Freeze state synchronization failed for {}", entity.getUUID(), error); }
    }

    public static void withMovementAllowed(Entity entity, Runnable action) {
        var allowed = ALLOWED_MOVEMENT.get(); allowed.put(entity, allowed.getOrDefault(entity, 0) + 1);
        try { action.run(); }
        finally {
            int remaining = allowed.getOrDefault(entity, 1) - 1;
            if (remaining <= 0) allowed.remove(entity); else allowed.put(entity, remaining);
            if (allowed.isEmpty()) ALLOWED_MOVEMENT.remove();
        }
    }
    public static boolean blocksPositionChange(Entity entity) {
        return !entity.level().isClientSide && isFrozen(entity) && !ALLOWED_MOVEMENT.get().containsKey(entity);
    }
    public static void enforce(Entity entity) {
        if (entity.level().isClientSide) { clientEnforce.accept(entity); return; }
        Frozen frozen = state(entity);
        if (frozen == null) return;
        if (!entity.position().equals(frozen.anchor)) withMovementAllowed(entity, () -> entity.setPos(frozen.anchor));
        var gaze = BodyslamFocus.facing(entity);
        float yaw = gaze == null ? frozen.yaw : gaze.yaw(), pitch = gaze == null ? frozen.pitch : gaze.pitch();
        entity.setYRot(yaw); entity.setXRot(pitch);
        entity.yRotO = yaw; entity.xRotO = pitch;
        entity.xo = frozen.anchor.x; entity.yo = frozen.anchor.y; entity.zo = frozen.anchor.z;
        entity.tickCount = frozen.tickCount;
        if (entity instanceof LivingEntity living) {
            living.setJumping(false); living.setSprinting(false);
            living.xxa = 0; living.yya = 0; living.zza = 0;
            living.yBodyRot = living.yBodyRotO = gaze == null ? frozen.bodyYaw : yaw;
            living.yHeadRot = living.yHeadRotO = gaze == null ? frozen.headYaw : yaw;
        }
    }
    /** Living metadata/equipment tick still runs. Preserve cooldown/death eligibility, not autonomous time. */
    public static void frozenLivingBaseTick(LivingEntity living) {
        enforce(living);
        if (living.hurtTime > 0) living.hurtTime--;
        // ServerPlayer.tick already maintains this independently, including while entity simulation is paused.
        if (!(living instanceof net.minecraft.server.level.ServerPlayer) && living.invulnerableTime > 0) living.invulnerableTime--;
    }
    /** Each known nonliving category has its physics and lifetime in its own tick body. */
    public static boolean pauseNonLivingSimulation(Entity entity) {
        if (entity instanceof LivingEntity || !isFrozen(entity)) return false;
        enforce(entity);
        if (entity instanceof ItemEntity item && item.getItem().isEmpty()) item.discard();
        return true;
    }
    private static void beforeOrAfter(Entity entity) { if (isFrozen(entity)) enforce(entity); }
    @SubscribeEvent(priority = EventPriority.HIGHEST) public static void entityPre(EntityTickEvent.Pre event) { beforeOrAfter(event.getEntity()); }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void entityPost(EntityTickEvent.Post event) { beforeOrAfter(event.getEntity()); }
    @SubscribeEvent(priority = EventPriority.HIGHEST) public static void playerPre(PlayerTickEvent.Pre event) { beforeOrAfter(event.getEntity()); }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void playerPost(PlayerTickEvent.Post event) { beforeOrAfter(event.getEntity()); }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        for (Frozen frozen : List.copyOf(ACTIVE.values())) {
            if (state(frozen.entity) == null) continue;
            enforce(frozen.entity);
            for (Binding binding : List.copyOf(frozen.adapters)) {
                try { binding.adapter.tickFrozen(frozen.entity); }
                catch (RuntimeException error) {
                    frozen.adapters.remove(binding);
                    LOGGER.error("Freeze adapter {} disabled after tick failure", binding.id, error);
                    try { binding.adapter.onThawed(frozen.entity); } catch (RuntimeException ignored) { }
                }
            }
        }
    }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void death(LivingDeathEvent event) { if (!event.isCanceled()) clear(event.getEntity()); }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { clear(event.getEntity()); }
    @SubscribeEvent public static void cloned(PlayerEvent.Clone event) { clear(event.getOriginal()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        for (Frozen frozen : List.copyOf(ACTIVE.values())) release(frozen, true);
        ACTIVE.clear(); ALLOWED_MOVEMENT.remove();
    }
    private EntityFreezeManager() {}
}
