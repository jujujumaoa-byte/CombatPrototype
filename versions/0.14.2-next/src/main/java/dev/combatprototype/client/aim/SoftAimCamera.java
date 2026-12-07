package dev.combatprototype.client.aim;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.AimGeometry;
import dev.combatprototype.aim.SoftAimMotion;
import dev.combatprototype.client.ClientBodyslamFocus;
import dev.combatprototype.client.ClientDimensionCutState;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ViewportEvent;

@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class SoftAimCamera {
    private static final SoftAimMotion MOTION = new SoftAimMotion();
    private static final SoftAimMotion.Offset ZERO = new SoftAimMotion.Offset(0, 0);
    private static long lastFrame, mouseAt;

    public static void mouse(double dx, double dy) {
        if (dx * dx + dy * dy >= .04) mouseAt = System.nanoTime();
    }

    static void reset() {
        lastFrame = 0;
        MOTION.reset();
    }

    static boolean working() { return ClientCombatAim.state() != null || !MOTION.atRest(); }

    static SoftAimMotion.Offset compute(Vec3 origin, float yaw, float pitch, float partial, double fov) {
        var mc = Minecraft.getInstance();
        var lock = ClientCombatAim.state();
        var target = ClientCombatAim.lockedTarget(mc);
        if (lock != null && !lock.cameraAllowed() || !ClientAimConfig.CAMERA.get() || mc.player == null
                || mc.screen != null || !mc.isWindowActive() || mc.getCameraEntity() != mc.player || !mc.player.isAlive()
                || StunManager.isStunned(mc.player) || EntityFreezeManager.isFrozen(mc.player)
                || CombatStatus.hasActionSession(mc.player)
                || mc.options.getCameraType().isFirstPerson() && !ClientAimConfig.FIRST_PERSON.get()
                || ClientBodyslamFocus.locksTurn(mc.player) || ClientDimensionCutState.cameraPose(partial) != null) {
            reset();
            return ZERO;
        }
        long now = System.nanoTime();
        double dt = lastFrame == 0 ? 0 : (now - lastFrame) * 1.0E-9;
        lastFrame = now;
        if (target == null) {
            if (MOTION.atRest()) { reset(); return ZERO; }
            return MOTION.step(dt, 0, 0, 0, 0, ClientAimConfig.RATE_X.get(), ClientAimConfig.RATE_Y.get(), .18, true);
        }
        var struck = target.struck();
        Vec3 focus = struck.getBoundingBox().getCenter().add(struck.getPosition(partial).subtract(struck.position()));
        Vec3 delta = focus.subtract(origin);
        float yawError = Mth.wrapDegrees(AimGeometry.yaw(delta) - yaw);
        float pitchError = AimGeometry.pitch(delta) - pitch;
        boolean suspended = (now - mouseAt) * 1.0E-9 < ClientAimConfig.MOUSE_RELEASE.get()
                || Math.abs(yawError) > 68 || delta.lengthSqr() < 1.2 || delta.horizontalDistanceSqr() < .18
                || ClientCombatAim.occluded();
        double vertical = Math.tan(Math.toRadians(Math.clamp(fov, 10, 150) * .5));
        double aspect = (double) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        double deadYaw = Math.toDegrees(Math.atan(vertical * aspect * ClientAimConfig.DEAD_X.get()));
        double deadPitch = Math.toDegrees(Math.atan(vertical * ClientAimConfig.DEAD_Y.get()));
        double scale = lock.playerTarget() ? ClientAimConfig.PLAYER_SCALE.get() : 1;
        return MOTION.step(dt, yawError * scale, pitchError * scale, deadYaw, deadPitch,
                ClientAimConfig.RATE_X.get() * scale, ClientAimConfig.RATE_Y.get() * scale,
                suspended ? .18 : ClientAimConfig.DAMPING.get(), suspended);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void vanilla(ViewportEvent.ComputeCameraAngles event) {
        if (OptionalPerspectiveCamera.present()) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || !working()) return;
        float partial = (float) event.getPartialTick();
        boolean front = mc.options.getCameraType().isMirrored();
        float yaw = event.getYaw() + (front ? 180 : 0), pitch = event.getPitch() * (front ? -1 : 1);
        Vec3 eye = mc.player.getEyePosition(partial);
        Vec3 camera = mc.options.getCameraType().isFirstPerson() ? eye : eye.subtract(Vec3.directionFromRotation(pitch, yaw).scale(4));
        var last = ClientCombatAim.viewport(mc);
        if (last != null) camera = last.camera();
        var change = compute(camera, yaw, pitch, partial, mc.options.fov().get());
        event.setYaw(event.getYaw() + (float) change.yaw());
        event.setPitch(Mth.clamp(event.getPitch() + (float) change.pitch() * (front ? -1 : 1), -89.9f, 89.9f));
    }
    private SoftAimCamera() {}
}
