package dev.combatprototype.visuals.client;

import dev.combatprototype.client.ClientDimensionCutState;
import dev.combatprototype.client.ClientDimensionCutTimelineEvent;
import dev.combatprototype.client.DimensionCutCameraController;
import dev.combatprototype.client.DimensionCutOrbit;
import dev.combatprototype.network.DimensionCutStatePayload;
import dev.combatprototype.visuals.VisualsMod;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

/**
 * V0.12 Gemini Rework production listener: binds the 6-bone Dimension Cut poses,
 * prevents close-up head clipping via FOV compensation, and renders the subtle climax vignette.
 */
@EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT)
public final class DimensionCutVisualListener {
    private static final double RETURN_HOLD = 2.0;
    private static final double RETURN_TICKS = 16.0;
    private static final DimensionCutVisualPolicy POLICY = new DimensionCutVisualPolicy();
    private static Object connection, level, player;
    private static long ticks;
    private static DimensionCutStatePayload data, resolved;
    private static CameraView lastShot;
    private static double lastFov;
    private static int lastCutBeat;
    private static final int[] CUT_BEATS={14,32,51,72};
    record Display(DimensionCutVisualPolicy.Sample sample, DimensionCutStatePayload data) {}
    public record CameraView(Vec3 position, float yaw, float pitch, float roll, boolean showActor) {}

    private static void context() {
        var mc = Minecraft.getInstance();
        if (connection != mc.getConnection()) POLICY.disconnect();
        if (connection != mc.getConnection() || level != mc.level || player != mc.player) {
            close();
            connection = mc.getConnection(); level = mc.level; player = mc.player;
        }
    }

    @SubscribeEvent public static void timeline(ClientDimensionCutTimelineEvent event) {
        context();
        var mc = Minecraft.getInstance();
        var p = event.data();
        if (mc.level == null || mc.player == null || !mc.player.isAlive() || connection == null
                || !p.dimension().equals(mc.level.dimension().location())) return;
        if (p.stage() < 0 || p.stage() >= DimensionCutVisualPolicy.Stage.values().length
                || p.branch() < 0 || p.branch() >= DimensionCutVisualPolicy.Branch.values().length) return;
        var key = new DimensionCutVisualPolicy.Key(p.ownerUuid(), p.instanceId(), p.token());
        int elapsed = p.stage() == DimensionCutStatePayload.CUT_START
                ? (int) ClientDimensionCutState.elapsed(0) : p.elapsedTicks();
        boolean accepted = POLICY.accept(new DimensionCutVisualPolicy.Input(key, p.sequence(),
                DimensionCutVisualPolicy.Stage.values()[p.stage()], DimensionCutVisualPolicy.Branch.values()[p.branch()],
                elapsed, p.durationTicks()), ticks);
        if (!accepted) return;
        if (p.stage() == DimensionCutStatePayload.CUT_RESOLVE && p.branch() == DimensionCutStatePayload.PERFECT) {
            ClientEffects.clearTimeStop(p.ownerUuid());
            resolved = p;
        } else if (p.branch() == DimensionCutStatePayload.PERFECT && (p.stage() == DimensionCutStatePayload.CUT_END
                || p.stage() == DimensionCutStatePayload.CAMERA_STOP)) {
            ClientEffects.clearTimeStop(p.ownerUuid());
        } else if (p.stage() == DimensionCutStatePayload.CUT_START && (data == null
                || data.stage() != DimensionCutStatePayload.CUT_START || !data.instanceId().equals(p.instanceId()))) {
            lastCutBeat=0;
            if (p.branch()==DimensionCutStatePayload.PERFECT && elapsed<=2)
                Foley.play("cut_draw", p.origin().add(0,1,0), .56f, 1.02f);
            while (lastCutBeat<CUT_BEATS.length && CUT_BEATS[lastCutBeat]<elapsed) lastCutBeat++;
            resolved = null;
            lastShot = null;
            lastFov = 0;
            if (p.branch() == DimensionCutStatePayload.PERFECT)
                FxParticles.suppressPerfect(p.ownerUuid(), p.origin(), p.radius());
        }
        data = POLICY.key() == null ? null : p;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void tick(ClientTickEvent.Pre event) {
        ticks++;
        context();
        if (resolved != null && recoveryAge(0) < 0) {
            clearRecovery();
        }
        var snapshot = ClientDimensionCutState.snapshot();
        POLICY.tick(ticks, data != null && snapshot != null && snapshot.instanceId().equals(data.instanceId())
                && snapshot.ownerUuid().equals(data.ownerUuid()) && snapshot.token() == data.token());
        if (POLICY.key() == null) data = null;
        if (data!=null && data.stage()==DimensionCutStatePayload.CUT_START && data.branch()==DimensionCutStatePayload.PERFECT) {
            var sample=POLICY.sample(ticks);
            if(sample!=null && lastCutBeat<CUT_BEATS.length && sample.effectTick()>=CUT_BEATS[lastCutBeat]){
                int beat=lastCutBeat++;
                var side=Vec3.directionFromRotation(0,data.yaw()+(beat%2==0?56:-64));
                boolean sheath=beat==CUT_BEATS.length-1;
                Foley.play(sheath?"sheath":"cut_distance",data.origin().add(0,1.1,0).add(side.scale(sheath?.35:2.+beat)),sheath?.24f:.35f,1+beat*.05f);
            }
        }
    }

    public static double environmentSoundGain(double tick) {
        return 1.0 - smooth(tick / 12);
    }

    public static float audioGain() {
        var view = perfect(0);
        if (view != null) return (float) environmentSoundGain(view.sample().effectTick());
        return (float) (1 - DimensionCutVisualPolicy.recoveryStrength(recoveryAge(0)));
    }

    public static double atmosphereIntensity(double tick) {
        return 0.80 * smooth(tick / 12) + 0.06 * smooth((tick - 54) / 14);
    }

    /**
     * Compensates FOV during the Perfect50 dolly-in close-up (Tick 38..50) so that at the core's
     * 1.88m dolly radius, the caster's head top and left-waist katana hilt stay 100% inside the frame.
     */
    @SubscribeEvent(priority = EventPriority.LOW) public static void onFov(ViewportEvent.ComputeFov event) {
        if (!event.usedConfiguredFov()) return;
        float partial = (float) event.getPartialTick();
        double age = recoveryAge(partial);
        if (age >= 0 && age < RETURN_TICKS && ownsReturnCamera() && lastFov > 0) {
            event.setFOV(Mth.lerp(returnProgress(age), lastFov, event.getFOV()));
            return;
        }
        var view = perfect(partial);
        if (view == null) return;
        double t = DimensionCutVisualPolicy.trackTick(view.sample().effectTick());
        double safeFov = 45 + 12 * smooth((t - 72) / 19);
        if (event.getFOV() < safeFov) event.setFOV(safeFov);
        if (view.data().cameraAudience()) {
            var camera = event.getCamera();
            lastShot = new CameraView(camera.getPosition(), camera.getYRot(), camera.getXRot(), 0, camera.isDetached());
            lastFov = event.getFOV();
        }
    }

    static Display perfect(float partial) {
        var view = display(partial);
        return view != null && view.data().branch() == DimensionCutStatePayload.PERFECT ? view : null;
    }

    static boolean ownsPerfectStop(UUID actor) {
        return (data != null && data.branch() == DimensionCutStatePayload.PERFECT && data.ownerUuid().equals(actor))
                || resolved != null && resolved.ownerUuid().equals(actor);
    }

    static Display display(float partial) {
        context();
        var snapshot = ClientDimensionCutState.snapshot();
        if (!VisualAssets.ready || data == null || snapshot == null
                || !snapshot.instanceId().equals(data.instanceId()) || snapshot.token() != data.token()) return null;
        var sample = POLICY.sample(ticks + partial);
        return sample == null ? null : new Display(sample, data);
    }

    static ClientEffects.Pose pose(UUID owner, float partial) {
        var view = display(partial);
        if (view == null || !view.data.ownerUuid().equals(owner)) return null;
        var sample = view.sample;
        return new ClientEffects.Pose(sample.animation(), "N12", "rework", sample.seconds());
    }

    static double recoveryAge(float partial) {
        context();
        var mc = Minecraft.getInstance();
        if (resolved == null || mc.player == null || !mc.player.isAlive() || mc.player.isSpectator()
                || mc.screen != null || !mc.isWindowActive()) return -1;
        var caster = mc.level.getEntity(resolved.ownerId());
        return caster == null || !caster.isAlive() || !caster.getUUID().equals(resolved.ownerUuid())
                ? -1 : POLICY.recoveryAge(ticks + partial);
    }

    static UUID recoveryInstance() { return resolved == null ? null : resolved.instanceId(); }

    static double iaidoTick(UUID actor, float partial) {
        var view = perfect(partial);
        if (view != null && view.data().ownerUuid().equals(actor)) return view.sample().effectTick();
        double age = recoveryAge(partial);
        return age >= 0 && resolved.ownerUuid().equals(actor) ? DimensionCutVisualPolicy.PERFECT_TICKS + age : -1;
    }

    static double chargeTick(UUID actor, float partial) {
        var view = display(partial);
        return view != null && view.data().branch() == DimensionCutStatePayload.NONE
                && view.data().ownerUuid().equals(actor) ? view.sample().effectTick() : -1;
    }

    private static boolean ownsReturnCamera() {
        var player = Minecraft.getInstance().player;
        return resolved.cameraAudience() && player != null && player.getUUID().equals(resolved.ownerUuid());
    }

    public static boolean returningFromCut(float partial) {
        double age = recoveryAge(partial);
        return age >= 0 && age < RETURN_TICKS && ownsReturnCamera();
    }

    public static CameraView camera(Vec3 position, float yaw, float pitch, float partial, boolean detached) {
        UUID activeCamera = DimensionCutCameraController.activeInstanceId();
        if (activeCamera != null) {
            var view = perfect(partial);
            if (view == null || !activeCamera.equals(view.data().instanceId())) return null;
            double tick = view.sample().effectTick();
            var origin = view.data().origin();
            var shot = DimensionCutOrbit.sample(origin.x, origin.y, origin.z, view.data().yaw(),
                    DimensionCutVisualPolicy.trackTick(tick), DimensionCutVisualPolicy.PERFECT_TICKS);
            position = new Vec3(shot.x(), shot.y(), shot.z());
            yaw = shot.yaw();
            pitch = shot.pitch();
            double radians = Math.toRadians(yaw);
            Vec3 right = new Vec3(-Math.cos(radians), 0, -Math.sin(radians));
            var impulse = DimensionCutMeshRenderer.cameraImpulse(view.sample().effectTick(),
                    (float) Math.toRadians(-view.data().yaw()), right);
            if (impulse == null) return new CameraView(position, yaw, pitch, 0, detached);
            Vec3 shifted = position.add(right.scale(impulse.side())).add(0, impulse.lift(), 0);
            return new CameraView(shifted, yaw + impulse.yaw(), pitch + impulse.pitch(), impulse.roll(), detached);
        }

        double age = recoveryAge(partial);
        if (age < 0 || age >= RETURN_TICKS || !ownsReturnCamera() || lastShot == null) return null;
        double progress = returnProgress(age);
        Vec3 pivot = resolved.origin();
        Vec3 from = lastShot.position().subtract(pivot);
        Vec3 to = position.subtract(pivot);
        double angle = Math.atan2(from.z, from.x);
        double endRadius = to.horizontalDistance();
        double endAngle = endRadius < 0.01 ? angle : Math.atan2(to.z, to.x);
        angle += Math.IEEEremainder(endAngle - angle, Math.TAU) * progress;
        double radius = Mth.lerp(progress, from.horizontalDistance(), endRadius);
        Vec3 current = pivot.add(Math.cos(angle) * radius, Mth.lerp(progress, from.y, to.y), Math.sin(angle) * radius);
        return new CameraView(current, Mth.rotLerp((float) progress, lastShot.yaw(), yaw),
                Mth.lerp((float) progress, lastShot.pitch(), pitch), 0, detached || current.distanceTo(position) > 0.85);
    }

    private static double returnProgress(double age) {
        return smooth((age - RETURN_HOLD) / (RETURN_TICKS - RETURN_HOLD));
    }

    static void close() {
        POLICY.close();
        data = null;
        clearRecovery();
    }

    private static void clearRecovery() {
        POLICY.clearRecovery();
        resolved = null;
        lastShot = null;
        lastFov = 0;
        DimensionCutFracture.clearLayout();
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        close(); POLICY.disconnect(); connection = null; level = null; player = null; ticks = 0;
    }

    private static double smooth(double x) {
        double c = Math.clamp(x, 0.0, 1.0);
        return c * c * (3.0 - 2.0 * c);
    }

    private DimensionCutVisualListener() {}
}
