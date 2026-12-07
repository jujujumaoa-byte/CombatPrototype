package dev.combatprototype.client.aim;

import com.mojang.blaze3d.platform.InputConstants;
import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.AimGeometry;
import dev.combatprototype.aim.TargetLock;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.client.ClientSlashState;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.CombatAimInputPayload;
import dev.combatprototype.network.TargetLockInputPayload;
import dev.combatprototype.network.TargetLockStatePayload;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientCombatAim {
    private static final KeyMapping LOCK_KEY = new KeyMapping("key.combatprototype.target_lock", KeyConflictContext.IN_GAME,
            InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_MIDDLE, KeyMapping.CATEGORY_GAMEPLAY);
    private static long actionSequence, lockSequence, requested, pendingUntil, lastFailure;
    private static int obscuredTicks;
    private static AimViewport viewport;
    private static TargetLockStatePayload locked;
    private static CameraType cameraType;
    private static boolean held, requestPending, requestedLock;

    public static void registerKeys(RegisterKeyMappingsEvent event) { event.register(LOCK_KEY); }

    static AimViewport viewport(Minecraft mc) {
        return viewport != null && viewport.player() == mc.player && viewport.level() == mc.level
                && cameraType == mc.options.getCameraType()
                && System.nanoTime() - viewport.time() <= 350_000_000L ? viewport : null;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void frame(RenderLevelStageEvent event) {
        var mc = Minecraft.getInstance();
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || mc.player == null || mc.level == null
                || mc.getCameraEntity() != mc.player || mc.screen != null) return;
        if (cameraType != null && cameraType != mc.options.getCameraType()) { clear(true); SoftAimCamera.reset(); }
        cameraType = mc.options.getCameraType();
        viewport = AimViewport.capture(mc.player, mc.level, event.getCamera(), event.getModelViewMatrix(), event.getProjectionMatrix(),
                event.getPartialTick().getGameTimeDeltaPartialTick(true));
        ClientSlashState.sampleCamera(attackView(mc, viewport, false));
    }

    public static boolean usesCameraAim(Minecraft mc) {
        return mc.player != null && mc.getConnection() != null && ClientAimConfig.CROSSHAIR.get() && CombatConfig.COMBAT_AIM_ENABLED.get()
                && mc.getConnection().hasChannel(CombatAimInputPayload.TYPE);
    }

    private static AimGeometry.View attackView(Minecraft mc, AimViewport frame, boolean allowTargetLock) {
        if (!mc.options.getCameraType().isMirrored()) return frame == null ? null : frame.view();

        // The front camera looks back at the player. Only an explicitly selected target can steer the attack.
        if (allowTargetLock && locked != null && frame != null) {
            Vec3 point = TargetLock.assistPoint(mc.player, lockedTarget(mc), frame.view());
            if (point != null) {
                Vec3 toTarget = point.subtract(mc.player.getEyePosition());
                if (toTarget.lengthSqr() >= .16) return AimGeometry.View.from(toTarget, Vec3.ZERO);
            }
        }
        return new AimGeometry.View(Mth.wrapDegrees(mc.player.getYRot()), mc.player.getXRot(), 0, 0, 0);
    }

    public static boolean sendAimed(CustomPacketPayload input) {
        var mc = Minecraft.getInstance();
        if (!usesCameraAim(mc) || mc.player == null || mc.level == null) return false;
        var view = attackView(mc, viewport(mc), TargetLock.supports(input));
        if (view == null || !view.valid()) return false;
        PacketDistributor.sendToServer(new CombatAimInputPayload(++actionSequence, mc.level.dimension().location(), mc.player.getId(), view, input));
        return true;
    }

    public static Entity cursorEntity(Minecraft mc) {
        if (mc.player == null) return null;
        boolean front = mc.options.getCameraType().isMirrored();
        var frame = viewport(mc);
        if (!front && (frame == null || !usesCameraAim(mc))) return mc.hitResult instanceof EntityHitResult hit ? hit.getEntity() : null;
        Vec3 eye = mc.player.getEyePosition();
        var point = front ? AimGeometry.crosshair(mc.player, eye, mc.player.getLookAngle())
                : AimGeometry.crosshair(mc.player, frame.camera(), frame.look());
        if (point.entity() == null) return null;
        double reach = mc.player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE);
        if (AimGeometry.nearestDistanceSquared(eye, point.entity().getBoundingBox()) > reach * reach
                || !AimGeometry.visible(mc.player, eye, point.position())) return null;
        return point.entity();
    }

    public static void receive(TargetLockStatePayload data) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.player.getId() != data.playerId()
                || !mc.level.dimension().location().equals(data.dimension()) || data.sequence() != requested || !gameplay(mc)) return;
        if (requestPending && requestedLock && data.targetId() < 0) failed(mc);
        requestPending = false;
        requestedLock = false;
        locked = data.targetId() < 0 ? null : data;
        if (locked == null) obscuredTicks = 0;
    }

    static TargetLockStatePayload state() { return locked; }
    static boolean occluded() { return obscuredTicks > 0; }

    static CombatTargets.Target lockedTarget(Minecraft mc) {
        if (locked == null || mc.level == null || mc.player == null) return null;
        Entity entity = mc.level.getEntity(locked.targetId());
        if (entity == null) {
            for (var part : mc.level.getPartEntities()) if (part.getId() == locked.targetId()) { entity = part; break; }
        }
        var target = AimGeometry.candidate(mc.player, entity);
        return target != null && target.core().getUUID().equals(locked.target()) ? target : null;
    }

    private static boolean gameplay(Minecraft mc) {
        return mc.getConnection() != null && mc.player != null && mc.level != null && mc.screen == null && mc.getOverlay() == null
                && mc.isWindowActive() && mc.player.isAlive() && !mc.player.isCreative() && !mc.player.isSpectator()
                && !StunManager.isStunned(mc.player) && !EntityFreezeManager.isFrozen(mc.player);
    }

    private static boolean lockAvailable(Minecraft mc) {
        return gameplay(mc) && ClientAimConfig.LOCK.get() && ClientAimConfig.CROSSHAIR.get() && CombatConfig.COMBAT_AIM_ENABLED.get()
                && CombatConfig.TARGET_LOCK_ENABLED.get() && mc.getConnection().hasChannel(TargetLockInputPayload.TYPE);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tick(ClientTickEvent.Pre event) {
        var mc = Minecraft.getInstance();
        boolean down = LOCK_KEY.isDown(), clicked = LOCK_KEY.consumeClick();
        while (LOCK_KEY.consumeClick()) { }
        boolean newPress = clicked && !held;
        held = down;
        if (!lockAvailable(mc) || cameraType != null && cameraType != mc.options.getCameraType()) { clear(true); SoftAimCamera.reset(); return; }
        if (requestPending && System.nanoTime() > pendingUntil) clear(true);
        if (newPress && toggle(mc) && LOCK_KEY.getKey().equals(mc.options.keyPickItem.getKey())) mc.options.keyPickItem.consumeClick();
        var target = lockedTarget(mc);
        if (locked == null) return;
        if (target == null) { clear(true); return; }
        var frame = viewport(mc);
        if (frame == null) return;
        if (AimGeometry.visiblePoint(mc.player, target.struck().getBoundingBox(), frame.camera(), frame.look(), -1.000001) == null) {
            if (++obscuredTicks >= CombatConfig.TARGET_LOCK_OCCLUSION.get()) clear(true);
        } else obscuredTicks = 0;
    }

    private static boolean toggle(Minecraft mc) {
        if (locked != null || requestPending) { clear(true); return true; }
        var frame = viewport(mc);
        if (frame == null) return false;
        var candidate = choose(mc, frame);
        if (candidate == null) { failed(mc); return false; }
        request(mc, candidate, frame.view());
        return true;
    }

    private record Candidate(CombatTargets.Target target, double screen, double distance) {
        boolean beats(Candidate old) {
            if (old == null) return true;
            if (Math.abs(screen - old.screen) > .000001) return screen < old.screen;
            if (Math.abs(distance - old.distance) > .000001) return distance < old.distance;
            return target.struck().getId() < old.target.struck().getId();
        }
    }

    private static CombatTargets.Target choose(Minecraft mc, AimViewport frame) {
        double reach = CombatConfig.TARGET_LOCK_RANGE.get();
        double aspect = (double) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        Vec3 eye = mc.player.getEyePosition();
        Candidate best = null;
        for (var entity : mc.level.getEntities(mc.player, new AABB(eye, eye).inflate(reach))) {
            var target = AimGeometry.candidate(mc.player, entity);
            if (target == null || target.core() instanceof Player && !CombatConfig.TARGET_LOCK_PVP.get()) continue;
            AABB box = entity.getBoundingBox();
            double distance = AimGeometry.nearestDistanceSquared(eye, box);
            if (distance > reach * reach) continue;
            Vec3 interpolation = entity.getPosition(frame.partial()).subtract(entity.position());
            for (Vec3 point : AimGeometry.points(box.move(interpolation), frame.camera(), frame.look())) {
                var projected = frame.project(point);
                if (projected == null || !projected.inViewport() || !AimGeometry.withinCone(frame.camera(), frame.look(), point, AimGeometry.SEARCH_COSINE)) continue;
                var candidate = new Candidate(target, projected.distanceSquared(aspect), distance);
                Vec3 actual = point.subtract(interpolation);
                if (candidate.beats(best) && AimGeometry.visible(mc.player, frame.camera(), actual) && AimGeometry.visible(mc.player, eye, actual)) best = candidate;
            }
        }
        return best == null ? null : best.target;
    }

    private static void failed(Minecraft mc) {
        long now = System.nanoTime();
        if (mc.player != null && now - lastFailure >= 1_000_000_000L) {
            lastFailure = now;
            mc.gui.setOverlayMessage(Component.translatable("combatprototype.target_lock.unavailable"), false);
        }
    }

    private static void request(Minecraft mc, CombatTargets.Target target, AimGeometry.View view) {
        if (mc.getConnection() == null || mc.player == null || mc.level == null
                || !mc.getConnection().hasChannel(TargetLockInputPayload.TYPE)) return;
        requested = ++lockSequence;
        requestedLock = target != null;
        requestPending = requestedLock;
        pendingUntil = System.nanoTime() + 1_500_000_000L;
        PacketDistributor.sendToServer(new TargetLockInputPayload(requested, mc.level.dimension().location(), mc.player.getId(),
                target == null ? -1 : target.struck().getId(), target == null ? null : target.core().getUUID(), view));
    }

    private static void clear(boolean send) {
        if (send && (locked != null || requestPending)) request(Minecraft.getInstance(), null, null);
        locked = null;
        requestPending = false;
        requestedLock = false;
        obscuredTicks = 0;
    }

    @SubscribeEvent public static void hud(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        var frame = viewport(mc);
        var target = lockedTarget(mc);
        if (target == null || frame == null || !gameplay(mc) || mc.options.hideGui || obscuredTicks > 0) return;
        var entity = target.struck();
        var point = entity.getBoundingBox().getCenter().add(entity.getPosition(frame.partial()).subtract(entity.position()));
        AimViewport.Screen screen = frame.project(point);
        if (screen == null || !screen.inViewport()) return;
        var g = event.getGuiGraphics();
        int x = Math.round((screen.x() + 1) * g.guiWidth() * .5f), y = Math.round((1 - screen.y()) * g.guiHeight() * .5f);
        int tint = locked.playerTarget() ? 0xd9ffbf9f : 0xd9bdede7;
        for (int side : new int[]{-1, 1}) {
            int outer = x + side * 10, inner = x + side * 5;
            g.hLine(outer, inner, y - 8, tint);
            g.hLine(outer, inner, y + 8, tint);
            g.vLine(outer, y - 8, y - 4, tint);
            g.vLine(outer, y + 4, y + 8, tint);
        }
    }

    @SubscribeEvent public static void screen(ScreenEvent.Opening e) { if (e.getNewScreen() != null) { clear(true); SoftAimCamera.reset(); } }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone e) { clear(false); SoftAimCamera.reset(); viewport = null; }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        clear(false); SoftAimCamera.reset(); viewport = null; cameraType = null; actionSequence = 0; lockSequence = 0; requested = 0; held = false;
    }
    private ClientCombatAim() {}
}
