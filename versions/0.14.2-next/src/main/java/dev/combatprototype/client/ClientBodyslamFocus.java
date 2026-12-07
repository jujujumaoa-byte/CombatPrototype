package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.network.BodyslamFocusPayload;
import dev.combatprototype.ultimate.BodyslamTimeline;
import dev.combatprototype.ultimate.BodyslamTimeline.Branch;
import dev.combatprototype.ultimate.BodyslamTimeline.Phase;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/** Views a server-authorized scene without moving the viewer or touching the selected camera mode. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientBodyslamFocus {
    private static BodyslamFocusPayload scene;
    private static ClientLevel level;
    private static long received;
    public record Shot(Vec3 position, float yaw, float pitch, float roll) {}
    /** Angle is relative to the caster's initial forward, not to the spinning body. */
    private record Framing(double angle, double distance, double height, double focus, double pair, double roll) {
        Framing to(Framing b, double fraction) {
            double t = BodyslamTimeline.smooth(fraction);
            return new Framing(Mth.lerp(t, angle, b.angle), Mth.lerp(t, distance, b.distance),
                    Mth.lerp(t, height, b.height), Mth.lerp(t, focus, b.focus), Mth.lerp(t, pair, b.pair),
                    Mth.lerp(t, roll, b.roll));
        }
    }
    private static final Framing LOW_WIDE = new Framing(25, 2.61, .28, 1.20, 0, -8);
    private static final Framing LOW_CLOSE = new Framing(26, 1.62, .17, 1.31, 0, -5);
    private static final Framing LUNGE = new Framing(71, 2.70, .99, 1.13, .43, -6);
    private static final Framing HEAD = new Framing(73, 2.28, 1.24, 1.27, .44, 4);
    private static final Framing DOWN = new Framing(97, 2.30, 1.67, .78, .48, -5);
    private static final Framing GROUND = new Framing(83, 2.45, 1.46, .68, .48, -6);
    private static final Framing SHOULDER = new Framing(57, 2.38, .79, 1.44, .43, -9);
    private static final Framing TOSS = new Framing(64, 2.94, .82, 1.24, .46, -6);
    private static final Framing EMBRACE = new Framing(81, 2.74, .95, 1.16, .44, -8);
    private static final Framing SPIN = new Framing(103, 3.10, 1.12, 1.20, .43, -10);
    private static final Framing LANDING = new Framing(88, 2.90, 1.32, .78, .46, -4);

    public static void receive(BodyslamFocusPayload packet) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimension().location().equals(packet.dimension())
                || !Double.isFinite(packet.origin().lengthSqr()) || !Float.isFinite(packet.yaw())) return;
        if (packet.active()) {
            scene = packet;
            level = mc.level;
            received = level.getGameTime();
        } else if (scene != null && scene.scene().equals(packet.scene())) clear();
    }

    private static BodyslamFocusPayload active(Minecraft mc) {
        if (scene == null) return null;
        if (level != mc.level || mc.player == null || !mc.player.isAlive()
                || level.getGameTime() >= received + BodyslamTimeline.SUPER_IMPACT + 8) {
            clear();
            return null;
        }
        return scene;
    }

    public static boolean locksTurn(Entity entity) {
        var mc = Minecraft.getInstance();
        return (entity == mc.player || entity == mc.getCameraEntity()) && active(mc) != null;
    }

    public static Shot shot(float partial) {
        var mc = Minecraft.getInstance();
        var shot = active(mc);
        if (shot == null || ClientDimensionCutState.cameraPose(partial) != null) return null;
        var actor = level.getPlayerByUUID(shot.caster());
        if (actor == null || !actor.isAlive()) return null;
        var current = ClientBodyslamState.caster(actor);
        if (current == null || !current.cast().equals(shot.scene()) || current.branch() == Branch.NONE
                || !BodyslamTimeline.cinematic(current.phase())) return null;
        var played = ClientBodyslamState.poseState(current, partial);
        double clock = ClientBodyslamState.motionTime(partial);
        Phase phase = played.branch() == Branch.NONE ? Phase.STARTUP : played.phase();
        double t = (clock - (phase == Phase.STARTUP ? shot.started() : played.phaseStarted()))
                / BodyslamTimeline.length(played.branch(), phase);
        Framing frame = switch (phase) {
            case STARTUP -> LOW_WIDE.to(LOW_CLOSE, t);
            case GRAB -> LOW_CLOSE.to(LUNGE, t);
            case HEAD_STRIKE -> LUNGE.to(HEAD, t / .65);
            case TARGET_DOWN -> HEAD.to(DOWN, t);
            case NORMAL_GROUND_SLAM -> DOWN.to(GROUND, t);
            case SUPER_SHOULDER_CARRY -> DOWN.to(SHOULDER, t / .72);
            case SUPER_TOSS -> SHOULDER.to(TOSS, t / .68);
            case SUPER_ASCEND -> TOSS.to(EMBRACE, t / .65);
            case SUPER_ROTATE -> EMBRACE.to(SPIN, t);
            case SUPER_DIVE -> SPIN.to(LANDING, t);
            case IMPACT -> current.branch() == Branch.SUPER ? LANDING : GROUND;
            default -> null;
        };
        if (frame == null) return null;
        double scale = actor.getScale();
        Vec3 actorPos = phase == Phase.STARTUP ? shot.origin() : ClientBodyslamState.renderedPosition(current, false, partial);
        Vec3 aim = actorPos.add(0, frame.focus * scale, 0);
        Vec3 aimAtCameraHeight = actorPos.add(0, frame.height * scale, 0);
        double distance = frame.distance * scale;
        if (frame.pair > 0) {
            Vec3 partner = ClientBodyslamState.renderedPosition(current, true, partial)
                    .add(ClientBodyslamState.aerialGripOffset(current, partial)).subtract(actorPos);
            // Support a full-range initial pull and a toss above the shoulder without losing either actor.
            Vec3 across = new Vec3(partner.x, 0, partner.z).scale(frame.pair);
            double elevation = switch (phase) {
                case SUPER_SHOULDER_CARRY, SUPER_TOSS, SUPER_ASCEND, SUPER_ROTATE, SUPER_DIVE -> Math.max(0, partner.y) * .45;
                default -> 0;
            };
            aim = aim.add(across).add(0, elevation, 0);
            aimAtCameraHeight = aimAtCameraHeight.add(across).add(0, elevation * .5, 0);
            distance += Math.max(0, partner.horizontalDistance() - 1.4 * scale) * .43;
        }
        Vec3 position = clearShot(aim, desired(aimAtCameraHeight, shot.yaw(), frame.angle, distance), actor);
        float roll = (float)frame.roll;
        if (position == null) {
            position = clearShot(aim, desired(aimAtCameraHeight, shot.yaw(), -frame.angle, distance), actor);
            roll = -roll;
        }
        if (position == null) {
            // Try a shorter flank shot before yielding to the ordinary camera in a cramped room.
            position = clearShot(aim, desired(aimAtCameraHeight, shot.yaw(), 87, distance * .59), actor);
            if (position == null) position = clearShot(aim, desired(aimAtCameraHeight, shot.yaw(), -87, distance * .59), actor);
            roll = 0;
        }
        if (position == null) return null;
        Vec3 line = aim.subtract(position);
        return new Shot(position, (float)(Mth.atan2(-line.x, line.z) * Mth.RAD_TO_DEG),
                (float)(-Mth.atan2(line.y, line.horizontalDistance()) * Mth.RAD_TO_DEG), roll);
    }

    private static Vec3 desired(Vec3 center, float yaw, double angle, double distance) {
        double direction = Math.toRadians(yaw - angle);
        return center.add(-Math.sin(direction) * distance, 0, Math.cos(direction) * distance);
    }

    private static Vec3 clearShot(Vec3 aim, Vec3 desired, Entity actor) {
        for (var offset : CAMERA_PROBES) {
            var hit = actor.level().clip(new ClipContext(aim.add(offset), desired.add(offset),
                    ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, actor));
            if (hit.getType() != HitResult.Type.MISS) return null;
        }
        return desired;
    }

    private static final Vec3[] CAMERA_PROBES = {Vec3.ZERO, new Vec3(.09, .08, .09), new Vec3(-.09, .08, -.09),
            new Vec3(.09, -.08, -.09), new Vec3(-.09, -.08, .09)};

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut ignored) { clear(); }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone ignored) { clear(); }
    private static void clear() { scene = null; level = null; }
    private ClientBodyslamFocus() {}
}
