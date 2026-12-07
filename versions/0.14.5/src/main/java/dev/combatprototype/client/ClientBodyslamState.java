package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.network.BodyslamStatePayload;
import dev.combatprototype.ultimate.BodyslamTimeline;
import dev.combatprototype.ultimate.BodyslamTimeline.Phase;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientBodyslamState {
    private static final Map<UUID, BodyslamStatePayload> CASTERS = new HashMap<>();
    private static final Map<UUID, BodyslamStatePayload> TARGETS = new HashMap<>();
    private static final Map<UUID, Entity> LOW = new HashMap<>();
    private static final Map<UUID, BodyslamStatePayload> MOTION_PREVIOUS = new HashMap<>();
    private static ClientLevel level;

    public static void receive(BodyslamStatePayload p) {
        var mc = Minecraft.getInstance();
        ensureLevel(mc.level);
        if (level == null || !level.dimension().location().equals(p.dimension()) || p.sequence() <= 0 || p.token() <= 0
                || p.phaseStarted() < p.started()
                || p.sampleTick() < p.phaseStarted() || !Double.isFinite(p.actorPos().lengthSqr())
                || !Double.isFinite(p.targetPos().lengthSqr()) || !Double.isFinite(p.impact().lengthSqr()) || !Float.isFinite(p.yaw())) return;
        var old = CASTERS.get(p.caster());
        if (old != null && (old.cast().equals(p.cast()) ? p.sequence() <= old.sequence() : p.phaseStarted() < old.phaseStarted())) return;
        if (old != null && !old.target().equals(BodyslamStatePayload.NONE) && (old.cast().equals(p.cast()) || old.postureEnds() == 0))
            TARGETS.computeIfPresent(old.target(), (ignored, frame) -> frame.cast().equals(old.cast()) ? null : frame);
        if (old != null && old.cast().equals(p.cast()) && old.sampleTick() < p.sampleTick()) MOTION_PREVIOUS.put(p.caster(), old);
        else if (old == null || !old.cast().equals(p.cast())) MOTION_PREVIOUS.remove(p.caster());
        CASTERS.put(p.caster(), p);
        if (p.branch()==BodyslamTimeline.Branch.MISS && p.phase()!=Phase.END && (old==null || !old.cast().equals(p.cast()) || old.branch()!=p.branch()))
            dev.combatprototype.client.bodyslam.BodyslamImpactRenderer.playMiss.accept(p.actorPos());
        if (!p.target().equals(BodyslamStatePayload.NONE) && (p.phase() != Phase.END || p.postureEnds() > now()))
            TARGETS.put(p.target(), p);
        ClientDimensionCutInputHandler.receive(p);
        refreshBoxes();
    }

    public static BodyslamStatePayload caster(Entity entity) {
        if (entity == null || entity.level() != level || !entity.isAlive()) return null;
        var p = CASTERS.get(entity.getUUID());
        return p != null && p.phase() != Phase.END && (p.branch() == BodyslamTimeline.Branch.NONE
                ? now() <= p.started() + 12000 : now() <= p.phaseStarted() + 45) ? p : null;
    }
    public static BodyslamStatePayload target(Entity entity) {
        if (entity == null || entity.level() != level || !entity.isAlive()) return null;
        var p = TARGETS.get(entity.getUUID());
        return p != null && p.targetId() == entity.getId() && (p.postureEnds() > 0 ? now() < p.postureEnds()
                : p.phase() != Phase.END && now() <= p.phaseStarted() + 45) ? p : null;
    }
    public static boolean isActor(Entity entity) {
        var p = caster(entity);
        return p != null && p.branch() != BodyslamTimeline.Branch.NONE;
    }
    public static boolean isControlled(Entity entity) {
        var target = target(entity);
        var caster = caster(entity);
        return caster != null && caster.branch() != BodyslamTimeline.Branch.NONE && caster.phase() != Phase.RECOVERY
                || target != null && target.postureEnds() == 0;
    }
    public static boolean isLow(Entity entity) {
        var p = target(entity);
        return p != null && p.phase().ordinal() >= Phase.TARGET_DOWN.ordinal();
    }
    public static long now() { return level == null ? 0 : level.getGameTime(); }
    /** Apply the same one-tick interpolation buffer to the body pose and its spatial samples. */
    public static double motionTime(float partial) { return now() + partial - 1; }
    public static BodyslamStatePayload poseState(BodyslamStatePayload p, float partial) {
        if (p == null || p.branch() == BodyslamTimeline.Branch.NONE || p.phaseStarted() <= motionTime(partial)) return p;
        var previous = MOTION_PREVIOUS.get(p.caster());
        return previous != null && previous.cast().equals(p.cast()) && previous.phase() != Phase.CHARGING ? previous : p;
    }
    /** Both bodies follow the same ordered samples during the cast, even with different vanilla smoothing. */
    public static Vec3 renderedPosition(BodyslamStatePayload p, boolean target, float partial) {
        var previous = MOTION_PREVIOUS.get(p.caster());
        Vec3 current = target ? p.targetPos() : p.actorPos();
        if (previous != null && previous.cast().equals(p.cast()) && (!target || p.target().equals(previous.target()))) {
            var before = target ? previous.targetPos() : previous.actorPos();
            double fraction = (motionTime(partial) - previous.sampleTick()) / (p.sampleTick() - previous.sampleTick());
            current = before.lerp(current, Math.clamp(fraction, 0, 1));
        }
        return current;
    }

    /** Seat the inverted model in the arms; collision continues to use the authoritative target anchor. */
    public static Vec3 aerialGripOffset(BodyslamStatePayload p, float partial) {
        if (p.branch() != BodyslamTimeline.Branch.SUPER || p.target().equals(BodyslamStatePayload.NONE)) return Vec3.ZERO;
        double age = motionTime(partial) - p.started();
        double catchStart = BodyslamTimeline.TOSS_END - 4, releaseStart = BodyslamTimeline.ROTATE_END + 8;
        double weight = BodyslamTimeline.smooth((age - catchStart) / 7)
                * (1 - BodyslamTimeline.smooth((age - releaseStart) / (BodyslamTimeline.SUPER_IMPACT - releaseStart)));
        if (weight == 0) return Vec3.ZERO;
        Vec3 reach = renderedPosition(p, false, partial).subtract(renderedPosition(p, true, partial));
        double distance = reach.horizontalDistance();
        double inset = distance < 1.0e-5 ? 0 : Math.clamp(distance - .56, 0, .32) / distance;
        return new Vec3(reach.x * inset, .41, reach.z * inset).scale(weight);
    }

    public static Vec3 renderOffset(Entity entity, BodyslamStatePayload p, boolean target, float partial) {
        if (p.branch() == BodyslamTimeline.Branch.NONE) return Vec3.ZERO;
        var rendered = new Vec3(Mth.lerp(partial, entity.xOld, entity.getX()),
                Mth.lerp(partial, entity.yOld, entity.getY()), Mth.lerp(partial, entity.zOld, entity.getZ()));
        Vec3 offset = renderedPosition(p, target, partial).subtract(rendered);
        if (p.postureEnds() == 0) return offset;
        long impact = p.postureEnds() - BodyslamTimeline.stunned(p.branch());
        return offset.scale(Math.clamp(1 - (now() + partial - impact) / 5, 0, 1));
    }
    public static List<BodyslamStatePayload> impacts() {
        long now = now();
        return CASTERS.values().stream().filter(p -> p.branch() != BodyslamTimeline.Branch.MISS && p.postureEnds() > 0
                && now < p.postureEnds() - BodyslamTimeline.stunned(p.branch()) + 26).toList();
    }
    private static void ensureLevel(ClientLevel current) {
        if (current == level) return;
        CASTERS.clear(); TARGETS.clear(); LOW.clear(); MOTION_PREVIOUS.clear();
        level = current;
    }
    private static void refreshBoxes() {
        if (level == null) return;
        LOW.entrySet().removeIf(entry -> {
            var entity = entry.getValue();
            if (isLow(entity)) return false;
            entity.refreshDimensions();
            return true;
        });
        for (var p : TARGETS.values()) {
            var entity = level.getEntity(p.targetId());
            if (isLow(entity) && LOW.putIfAbsent(entity.getUUID(), entity) == null) entity.refreshDimensions();
        }
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Pre e) {
        ensureLevel(Minecraft.getInstance().level);
        long now = now();
        CASTERS.values().removeIf(p -> p.phaseStarted() + (p.branch() == BodyslamTimeline.Branch.NONE && p.phase() != Phase.END ? 12000 : 240) < now);
        MOTION_PREVIOUS.keySet().retainAll(CASTERS.keySet());
        TARGETS.values().removeIf(p -> p.postureEnds() > 0 ? p.postureEnds() <= now : now > p.phaseStarted() + 45);
        refreshBoxes();
    }
    @SubscribeEvent public static void hud(RenderGuiEvent.Post e) {
        var mc = Minecraft.getInstance();
        var p = caster(mc.player);
        if (p == null || mc.options.hideGui) return;
        long age = Math.clamp(now() - p.started(), 0, BodyslamTimeline.FULL);
        Component message = switch (p.phase()) {
            case CHARGING -> Component.translatable("combatprototype.bodyslam.charge", age, BodyslamTimeline.FULL);
            case STARTUP -> p.branch() != BodyslamTimeline.Branch.NONE ? null
                    : Component.translatable(now() - p.phaseStarted() < BodyslamTimeline.SUPER_WINDOW
                            ? "combatprototype.bodyslam.super_window" : "combatprototype.bodyslam.ready");
            default -> null;
        };
        if (message == null) return;
        var g = e.getGuiGraphics();
        g.drawCenteredString(mc.font, message, g.guiWidth() / 2, g.guiHeight() - 66, 0xFFBE80);
    }
    private ClientBodyslamState() {}
}
