package dev.combatprototype.defense;

import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.network.BodyslamFocusPayload;
import dev.combatprototype.network.BodyslamStatePayload;
import dev.combatprototype.network.CombatNetworking;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** Shot membership and gaze leases belong to a released cast, never to the charge or time-stop source. */
public final class BodyslamFocus {
    public static final double RADIUS = 10;
    public static Predicate<Entity> clientTurnLocked = ignored -> false;
    private static final Map<UUID, Scene> SCENES = new HashMap<>();
    private static final Map<LivingEntity, Lease> GAZE = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Scene> CAMERAS = new IdentityHashMap<>();

    public record Facing(float yaw, float pitch) {}
    private record Scene(UUID id, ServerPlayer caster, ServerLevel level, Vec3 anchor, float yaw, long start,
                         BooleanSupplier focusAudience) {
        BodyslamFocusPayload packet(boolean active) {
            return new BodyslamFocusPayload(level.dimension().location(), caster.getUUID(), id, anchor, yaw, start, active);
        }
    }
    private record Lease(Scene scene, float yaw, float pitch, float body, float head) {
        Lease(Scene scene, LivingEntity viewer) {
            this(scene, viewer.getYRot(), viewer.getXRot(), viewer.yBodyRot, viewer.getYHeadRot());
        }
        Lease follow(Scene next) { return new Lease(next, yaw, pitch, body, head); }
    }

    static void start(UUID id, ServerPlayer caster, Vec3 origin, float yaw, long now, BooleanSupplier focusAudience) {
        SCENES.put(id, new Scene(id, caster, caster.serverLevel(), origin, yaw, now, focusAudience));
        refresh();
    }

    static void stop(UUID id) {
        if (SCENES.remove(id) != null) refresh();
    }

    static void step() { if (!SCENES.isEmpty()) refresh(); }

    static void clear() { SCENES.clear(); refresh(); }

    public static Facing facing(Entity viewer) {
        if (viewer.level().isClientSide || !(viewer instanceof LivingEntity)) return null;
        Lease lease = GAZE.get(viewer);
        if (lease == null || !withinVenue(viewer, lease.scene)) return null;
        Vec3 delta = lease.scene.caster.getEyePosition().subtract(viewer.getEyePosition());
        double horizontal = delta.horizontalDistance();
        float yaw = horizontal < 1.0e-6 ? lease.yaw : (float)(Mth.atan2(-delta.x, delta.z) * Mth.RAD_TO_DEG);
        float pitch = delta.lengthSqr() < 1.0e-12 ? lease.pitch : (float)(-Mth.atan2(delta.y, horizontal) * Mth.RAD_TO_DEG);
        return new Facing(yaw, pitch);
    }

    private static boolean valid(Entity viewer, Scene scene) {
        return viewer.level() == scene.level && viewer.isAlive() && !viewer.isRemoved()
                && (!(viewer instanceof ServerPlayer player) || !player.hasDisconnected())
                && scene.caster.level() == scene.level && scene.caster.isAlive() && !scene.caster.isRemoved()
                && !scene.caster.hasDisconnected();
    }

    private static boolean withinVenue(Entity viewer, Scene scene) {
        return valid(viewer, scene) && viewer.position().distanceToSqr(scene.anchor) <= RADIUS * RADIUS;
    }

    private static Scene nearer(Entity viewer, Scene a, Scene b) {
        int compare = Double.compare(viewer.position().distanceToSqr(a.anchor), viewer.position().distanceToSqr(b.anchor));
        return compare < 0 || compare == 0 && a.id.compareTo(b.id) < 0 ? a : b;
    }

    private static void refresh() {
        Map<LivingEntity, Scene> expected = new IdentityHashMap<>();
        Map<ServerPlayer, Scene> shots = new IdentityHashMap<>();
        for (var scene : SCENES.values()) {
            if (!valid(scene.caster, scene)) continue;
            shots.put(scene.caster, scene);
        }
        for (var scene : SCENES.values()) {
            if (!valid(scene.caster, scene)) continue;
            // Keep the audience in the original arena while the performers are airborne.
            if (BodyslamManager.heldTarget(scene.caster) instanceof ServerPlayer target && valid(target, scene))
                shots.putIfAbsent(target, scene);
            if (!scene.focusAudience.getAsBoolean()) continue;
            for (var viewer : scene.level.getEntitiesOfClass(LivingEntity.class, new AABB(scene.anchor, scene.anchor).inflate(RADIUS + .01),
                    entity -> !(entity instanceof ServerPlayer) && withinVenue(entity, scene) && !BodyslamManager.isActorActive(entity)
                            && !BodyslamManager.controlsMotion(entity))) {
                expected.merge(viewer, scene, (a, b) -> nearer(viewer, a, b));
            }
        }
        for (Iterator<Map.Entry<LivingEntity, Lease>> it = GAZE.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            var viewer = entry.getKey();
            var lease = entry.getValue();
            if (expected.containsKey(viewer)) continue;
            it.remove();
            if (viewer.level() != lease.scene.level || !viewer.isAlive() || viewer.isRemoved()) continue;
            if (EntityFreezeManager.isFrozen(viewer)) {
                EntityFreezeManager.enforce(viewer);
                CombatNetworking.syncFreezeFacing(viewer);
            } else apply(viewer, lease.yaw, lease.pitch, lease.body, lease.head);
        }
        expected.forEach((viewer, scene) -> {
            Lease lease = GAZE.get(viewer);
            boolean changed = lease == null || lease.scene != scene;
            if (changed) GAZE.put(viewer, lease == null ? new Lease(scene, viewer) : lease.follow(scene));
            var gaze = facing(viewer);
            if (gaze == null) return;
            apply(viewer, gaze.yaw, gaze.pitch, gaze.yaw, gaze.yaw);
            if (EntityFreezeManager.isFrozen(viewer) && (changed || (viewer.level().getGameTime() % 4 == 0)))
                CombatNetworking.syncFreezeFacing(viewer);
            if (viewer instanceof ServerPlayer player) shots.putIfAbsent(player, scene);
        });
        CAMERAS.forEach((viewer, scene) -> { if (!shots.containsKey(viewer)) send(viewer, scene, false); });
        shots.forEach((viewer, scene) -> { if (CAMERAS.get(viewer) != scene) send(viewer, scene, true); });
        CAMERAS.clear();
        CAMERAS.putAll(shots);
    }

    private static void apply(LivingEntity viewer, float yaw, float pitch, float body, float head) {
        viewer.setYRot(yaw); viewer.yRotO = yaw;
        viewer.setXRot(pitch); viewer.xRotO = pitch;
        viewer.yBodyRot = viewer.yBodyRotO = body;
        viewer.yHeadRot = viewer.yHeadRotO = head;
    }

    private static void send(ServerPlayer player, Scene scene, boolean active) {
        if (player.connection != null && !player.hasDisconnected() && player.connection.getConnection().channel() != null
                && player.connection.hasChannel(BodyslamStatePayload.TYPE)
                && player.connection.hasChannel(BodyslamFocusPayload.TYPE)) PacketDistributor.sendToPlayer(player, scene.packet(active));
    }

    private BodyslamFocus() {}
}
