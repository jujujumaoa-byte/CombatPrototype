package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.client.bodyslam.BodyslamAudio;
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
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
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
                || p.phaseStarted() < p.started() || p.postureEnds() > 0
                && (p.branch() == BodyslamTimeline.Branch.NONE || p.branch() == BodyslamTimeline.Branch.MISS
                        || p.sampleTick() < p.impactTick())
                || p.sampleTick() < p.phaseStarted() || !Double.isFinite(p.actorPos().lengthSqr())
                || !Double.isFinite(p.targetPos().lengthSqr()) || !Double.isFinite(p.impact().lengthSqr()) || !Float.isFinite(p.yaw())) return;
        var old = CASTERS.get(p.caster());
        if (old != null && (old.cast().equals(p.cast()) ? p.sequence() <= old.sequence() : p.phaseStarted() < old.phaseStarted())) return;
        if (old != null && !old.target().equals(BodyslamStatePayload.NONE) && (old.cast().equals(p.cast()) || old.postureEnds() == 0))
            TARGETS.computeIfPresent(old.target(), (ignored, frame) -> frame.cast().equals(old.cast()) ? null : frame);
        if (old != null && old.cast().equals(p.cast()) && old.sampleTick() < p.sampleTick()) MOTION_PREVIOUS.put(p.caster(), old);
        else if (old == null || !old.cast().equals(p.cast())) MOTION_PREVIOUS.remove(p.caster());
        CASTERS.put(p.caster(), p);
        BodyslamAudio.receive(old, p);
        if (!p.target().equals(BodyslamStatePayload.NONE) && (p.phase() != Phase.END || p.postureEnds() > now()))
            TARGETS.put(p.target(), p);
        ClientDimensionCutInputHandler.receive(p);
        refreshBoxes();
    }

    public static BodyslamStatePayload caster(Entity entity) {
        if (entity == null || entity.level() != level || !entity.isAlive()) return null;
        var p = CASTERS.get(entity.getUUID());
        return p != null && p.phase() != Phase.END && (p.branch() == BodyslamTimeline.Branch.NONE
                ? now() <= p.started() + 12000 : now() <= Math.max(p.sampleTick()+45,p.started()+p.timing().end(p.branch())+2)) ? p : null;
    }
    public static BodyslamStatePayload target(Entity entity) {
        if (entity == null || entity.level() != level || !entity.isAlive()) return null;
        var p = TARGETS.get(entity.getUUID());
        return p != null && p.targetId() == entity.getId() && (p.postureEnds() > 0 ? now() < p.postureEnds()
                : p.phase() != Phase.END && now() <= p.phaseStarted() + 45) ? p : null;
    }
    public static boolean isActor(Entity entity) {
        var p = caster(entity);
        return p != null && p.timing().locksMotion(p.branch(), p.phase());
    }
    public static boolean isControlled(Entity entity) {
        var target = target(entity);
        var caster = caster(entity);
        return caster != null && caster.timing().locksMotion(caster.branch(), caster.phase())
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
        // Freeze the contact sample itself, even when vanilla still interpolates from the airborne sample.
        if(p.timing()==BodyslamTimeline.B && p.postureEnds()>0)return current;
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
        var timing = p.timing();
        if(timing==BodyslamTimeline.B){
            if(age<=52 || age>=115)return Vec3.ZERO;
            double drop=BodyslamTimeline.smooth((age-98)/17);
            Vec3 reach=Vec3.directionFromRotation(0,p.yaw()).scale(.76*(1-drop));
            Vec3 orbit=reach.yRot((float)-Math.toRadians(timing.spin(age))).subtract(reach);
            var victim=level.getEntity(p.targetId());
            if(victim!=null && orbit.lengthSqr()>.00001){
                Vec3 from=renderedPosition(p,true,partial).add(0,.45,0);
                var block=level.clip(new ClipContext(from,from.add(orbit),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,victim));
                if(block.getType()!=HitResult.Type.MISS)orbit=orbit.scale(Math.clamp((from.distanceTo(block.getLocation())-.23)/orbit.length(),0,1));
            }
            return orbit;
        }
        double catchStart = timing.tossEnd - 4;
        double releaseStart = timing.rotateEnd + (timing.superImpact - timing.rotateEnd) * .5;
        double weight = BodyslamTimeline.smooth((age - catchStart) / 7)
                * (1 - BodyslamTimeline.smooth((age - releaseStart) / (timing.superImpact - releaseStart)));
        double pickup = BodyslamTimeline.smooth((age-timing.head-.25)/2.0)
                * (1-BodyslamTimeline.smooth((age-timing.split-4)/(timing.shoulderEnd-timing.split-4)));
        if (weight == 0 && pickup == 0) return Vec3.ZERO;
        Vec3 actor = renderedPosition(p, false, partial);
        Vec3 partner = renderedPosition(p, true, partial);
        Vec3 orbit = Vec3.ZERO;
        Vec3 reach = actor.subtract(partner.add(orbit));
        double distance = reach.horizontalDistance();
        double inset = distance < 1.0e-5 ? 0 : Math.clamp(distance - .56, 0, .32) / distance;
        Vec3 seated=orbit.add(new Vec3(reach.x*inset,.41,reach.z*inset).scale(weight));
        if(pickup>0){
            var pose=poseState(p,partial);
            double u=BodyslamTimeline.smooth((motionTime(partial)-pose.phaseStarted())/
                    Math.max(1,timing.length(p.branch(),pose.phase())));
            double tilt=Math.toRadians(pose.phase()==Phase.TARGET_DOWN ? -18+108*u : 90-8*u);
            var victim=level.getEntity(p.targetId());
            if(victim instanceof net.minecraft.world.entity.LivingEntity living && living.getUUID().equals(p.target())){
                Vec3 forward=Vec3.directionFromRotation(0,p.yaw());
                Vec3 side=new Vec3(-forward.z,0,forward.x);
                double height=living.getType().getDimensions().height()*living.getScale();
                float facing=net.minecraft.util.Mth.rotLerp(partial,living.yBodyRotO,living.yBodyRot);
                Vec3 tiltAxis=forward.yRot((float)Math.toRadians(net.minecraft.util.Mth.wrapDegrees(facing-p.yaw()-180)));
                double bodyLift=Math.abs(Math.sin(tilt))*living.getDimensions(living.getPose()).height()*.15;
                // A horizontal partner's sternum lies almost a block ahead of its feet pivot.
                Vec3 chest=partner.add(tiltAxis.scale(height*.56*Math.sin(tilt)))
                        .add(0,bodyLift+height*.56*Math.cos(tilt),0);
                Vec3 grip=actor.add(forward.scale(.39)).add(side.scale(.11)).add(0,1.15,0);
                seated=seated.lerp(grip.subtract(chest),pickup);
            }
        }
        return seated;
    }

    public static Vec3 renderOffset(Entity entity, BodyslamStatePayload p, boolean target, float partial) {
        if (p.branch() == BodyslamTimeline.Branch.NONE) return Vec3.ZERO;
        var rendered = new Vec3(Mth.lerp(partial, entity.xOld, entity.getX()),
                Mth.lerp(partial, entity.yOld, entity.getY()), Mth.lerp(partial, entity.zOld, entity.getZ()));
        Vec3 offset = renderedPosition(p, target, partial).subtract(rendered);
        if (p.postureEnds() == 0) {
            return !target && !p.timing().locksMotion(p.branch(), p.phase()) ? Vec3.ZERO : offset;
        }
        long impact = p.impactTick();
        // A fast descent can still be in the vanilla remote interpolation queue after contact.
        // Keep the pair on its authoritative ground anchors through the visual hold.
        return offset.scale(Math.clamp(1 - (motionTime(partial) - impact - 4) / 4, 0, 1));
    }
    public static List<BodyslamStatePayload> impacts() {
        long now = now();
        return CASTERS.values().stream().filter(p -> p.branch() != BodyslamTimeline.Branch.MISS && p.postureEnds() > 0
                && now < p.impactTick() + 26).toList();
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
