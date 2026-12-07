package dev.combatprototype.client.bodyslam;

import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.client.ClientBodyslamState;
import dev.combatprototype.network.BodyslamStatePayload;
import dev.combatprototype.ultimate.BodyslamTimeline;
import dev.combatprototype.ultimate.BodyslamTimeline.Phase;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Authored local rotations for the vanilla wide/slim six-part player rig. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class BodyslamRig {
    private static final ResourceLocation RESOURCE = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "animations/bodyslam_rig.json");
    private static final boolean NEW_POSES = Boolean.parseBoolean(System.getProperty("combatprototype.bodyslam.newPoses", "true"));
    private static volatile Map<Phase, Key[]> clips = Map.of(), revised = Map.of();
    private static volatile Key[] normalRecovery, missRecovery;
    public static boolean newPoses() { return NEW_POSES; }
    private record Key(double time, float[] degrees) {}
    public record Frame(Phase phase, float[] angles, float weight, float rootYaw, float rootPitch, float floorContact) {}
    public static long renderedBodies, renderedHands;

    @SubscribeEvent public static void register(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener) resources -> {
            try (var stream = resources.open(RESOURCE);
                 var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                var data = JsonParser.parseReader(reader).getAsJsonObject();
                var loaded = readClips(data.getAsJsonObject("clips"));
                for (Phase phase : Phase.values())
                    if (phase != Phase.CHARGING && phase != Phase.END && !loaded.containsKey(phase))
                        throw new IllegalArgumentException("Missing clip " + phase);
                if (data.has("revised")) {
                    var newClips = data.getAsJsonObject("revised");
                    revised = readClips(newClips.getAsJsonObject("clips"));
                    normalRecovery = readKeys(newClips.getAsJsonArray("normalRecovery"), "normalRecovery");
                    missRecovery = readKeys(newClips.getAsJsonArray("missRecovery"), "missRecovery");
                } else {
                    revised = Map.of();
                    normalRecovery = missRecovery = null;
                }
                clips = Map.copyOf(loaded);
            } catch (RuntimeException | java.io.IOException error) {
                LogUtils.getLogger().error("Could not load the bodyslam player rig", error);
            }
        });
    }

    private static Map<Phase, Key[]> readClips(com.google.gson.JsonObject authored) {
        var loaded = new EnumMap<Phase, Key[]>(Phase.class);
        for (var entry : authored.entrySet()) {
            Phase phase = Phase.valueOf(entry.getKey());
            loaded.put(phase, readKeys(entry.getValue().getAsJsonArray(), phase.name()));
        }
        return Map.copyOf(loaded);
    }

    private static Key[] readKeys(com.google.gson.JsonArray source, String phase) {
        if (source.size() < 2) throw new IllegalArgumentException("Missing keyframes in " + phase);
        Key[] keys = new Key[source.size()];
        double previous = -1;
        for (int i = 0; i < keys.length; i++) {
            var frame = source.get(i).getAsJsonArray();
            if (frame.size() != 19 && frame.size() != 21)
                throw new IllegalArgumentException("Expected six XYZ triples and optional elbow angles in " + phase);
            double time = frame.get(0).getAsDouble();
            if (!Double.isFinite(time) || time <= previous || time < 0 || time > 1)
                throw new IllegalArgumentException("Invalid keyframe order in " + phase);
            float[] rotation = new float[20];
            for (int j = 0; j < frame.size() - 1; j++) {
                float number = frame.get(j + 1).getAsFloat();
                if (!Float.isFinite(number)) throw new IllegalArgumentException("Invalid rotation in " + phase);
                rotation[j] = number;
            }
            keys[i] = new Key(time, rotation);
            previous = time;
        }
        if (keys[0].time != 0 || keys[keys.length - 1].time != 1)
            throw new IllegalArgumentException("Clip must cover 0 to 1 in " + phase);
        return keys;
    }

    public static Frame sample(BodyslamStatePayload state, float partial) {
        state = ClientBodyslamState.poseState(state, partial);
        if (state == null || state.phase() == Phase.CHARGING || state.phase() == Phase.END || clips.isEmpty()) return null;
        double clock = state.branch() == BodyslamTimeline.Branch.NONE
                ? ClientBodyslamState.now() + partial : ClientBodyslamState.motionTime(partial);
        if (state.timing() == BodyslamTimeline.B && state.branch() != BodyslamTimeline.Branch.NONE
                && state.branch() != BodyslamTimeline.Branch.MISS && !BodyslamStatePayload.NONE.equals(state.target()))
            return BodyslamTheatre.actor(state, clock - state.started());
        float age = (float)Math.max(0, clock - state.phaseStarted());
        boolean ready = state.phase() == Phase.STARTUP && state.branch() == BodyslamTimeline.Branch.NONE;
        float position = ready ? 0 : Mth.clamp(age / state.timing().length(state.branch(), state.phase()), 0, 1);
        var keys = NEW_POSES ? revised.getOrDefault(state.phase(), clips.get(state.phase())) : clips.get(state.phase());
        if (NEW_POSES && state.phase() == Phase.IMPACT
                && state.branch() == BodyslamTimeline.Branch.NORMAL && normalRecovery != null) keys = normalRecovery;
        if (state.phase() == Phase.RECOVERY) {
            if (state.branch() == BodyslamTimeline.Branch.MISS) {
                if (NEW_POSES && missRecovery != null) keys = missRecovery;
                else {
                    keys = clips.get(Phase.GRAB);
                    position = 1;
                }
            } else if (NEW_POSES && state.branch() == BodyslamTimeline.Branch.NORMAL && normalRecovery != null) {
                keys = normalRecovery;
            }
        }
        if (state.phase() == Phase.IMPACT && NEW_POSES) position = 0;
        int i = 1;
        while (i < keys.length - 1 && keys[i].time < position) i++;
        var a = keys[i - 1];
        var b = keys[i];
        float t = (float)BodyslamTimeline.smooth((position - a.time) / (b.time - a.time));
        var angles = new float[20];
        for (int index = 0; index < angles.length; index++) angles[index] = Mth.lerp(t, a.degrees[index], b.degrees[index]);
        if(state.phase()==Phase.SUPER_ASCEND || state.phase()==Phase.SUPER_ROTATE){
            float grip=state.phase()==Phase.SUPER_ASCEND?Mth.clamp((position-.5f)*2,0,1):1-position*.35f;
            angles[6]-=12*grip;angles[9]-=12*grip;
            angles[18]-=15*grip;angles[19]+=15*grip;
        }
        double performanceAge = Math.max(0, clock - state.started());
        float spin = state.branch() == BodyslamTimeline.Branch.SUPER ? (float)state.timing().spin(performanceAge) : 0;
        float pitch = state.phase() == Phase.SUPER_DIVE ? 18 * (float)Math.sin(position * Math.PI) : 0;
        float weight = ready ? (float)BodyslamTimeline.smooth(age / 4) : state.phase() == Phase.RECOVERY
                ? (float)(1 - BodyslamTimeline.smooth(age / state.timing().length(state.branch(), state.phase()))) : 1;
        float floorContact = switch (state.phase()) {
            case NORMAL_GROUND_SLAM -> NEW_POSES && state.timing() == BodyslamTimeline.B
                    ? 1 - (float)Math.sin(position * Math.PI) : weight;
            case SUPER_ASCEND -> (float)BodyslamTimeline.smooth(1 - position / .18);
            case SUPER_ROTATE -> 0;
            case SUPER_DIVE -> (float)BodyslamTimeline.smooth((position - .9) / .1);
            default -> weight;
        };
        return new Frame(state.phase(), angles, weight, spin, pitch, floorContact);
    }

    /** Victim root pitch also works on custom mobs whose individual bones belong to another renderer. */
    public static float victimTilt(BodyslamStatePayload pose, float progress, float legacy, float partial) {
        if (pose.timing()==BodyslamTimeline.B && pose.branch()!=BodyslamTimeline.Branch.NONE && pose.branch()!=BodyslamTimeline.Branch.MISS) {
            double tick=ClientBodyslamState.motionTime(partial)-pose.started();
            return BodyslamTheatre.partnerPitch(pose.branch()==BodyslamTimeline.Branch.SUPER,tick);
        }
        return switch (pose.phase()) {
            case HEAD_STRIKE -> Mth.lerp(progress, -6, -18);
            case TARGET_DOWN -> Mth.lerp(progress, -18, pose.branch() == BodyslamTimeline.Branch.NORMAL ? 34 : 90);
            case NORMAL_GROUND_SLAM -> progress < .66F
                    ? Mth.lerp(progress / .66F, 34, 152) : Mth.lerp((progress - .66F) / .34F, 152, 90);
            default -> legacy;
        };
    }

    // Chest, head, shoulders, hips and elbows share the authoritative phase clock of the throw.
    private static float[] held(float chest,float head,float right,float left,float thigh,float knee,float elbow,float twist){
        return new float[]{chest,twist,0, head,-twist*.4F,0, right,-12,8,left,14,-8,
                thigh,0,knee,thigh-8,0,-knee,-elbow,elbow};
    }
    private static final float[] REACH=held(10,3,-36,-30,-12,4,23,0),
            CLASP=held(23,12,-74,-70,-32,9,54,4),
            BUTT=held(-18,-35,-48,-46,-16,7,34,-4),
            CARRY=held(29,18,-93,-85,-62,12,71,5),
            LOOSE=held(9,-11,-53,-61,-79,17,34,-3),
            TUCK=held(30,17,-112,-105,-101,11,83,0),
            DIVE=held(16,12,-94,-92,-36,4,66,0),
            LANDED=held(-13,-18,-57,-52,12,10,36,-5);
    public static Frame sampleVictim(BodyslamStatePayload state,float partial){
        var pose=ClientBodyslamState.poseState(state,partial);
        var phase=pose.phase();
        double clock=ClientBodyslamState.motionTime(partial);
        if (pose.timing() == BodyslamTimeline.B && pose.branch() != BodyslamTimeline.Branch.NONE
                && pose.branch() != BodyslamTimeline.Branch.MISS && !BodyslamStatePayload.NONE.equals(pose.target()))
            return BodyslamTheatre.partner(pose, clock - pose.started());
        float u=(float)Math.clamp((clock-pose.phaseStarted())/Math.max(1,pose.timing().length(pose.branch(),phase)),0,1);
        float[] from,to;
        switch(phase){
            case GRAB -> {from=REACH;to=CLASP;}
            case HEAD_STRIKE -> {from=CLASP;to=CLASP;}
            case TARGET_DOWN -> {
                float age=(float)(clock-pose.phaseStarted());
                if(age<1){from=CLASP;to=BUTT;u=Math.clamp(age,0,1);}
                else{from=BUTT;to=CARRY;u=Math.clamp((age-1)/4,0,1);}
            }
            case SUPER_SHOULDER_CARRY -> {from=CARRY;to=CLASP;}
            case SUPER_TOSS -> {from=CLASP;to=LOOSE;}
            case SUPER_ASCEND -> {from=LOOSE;to=TUCK;u=Math.clamp((u-.48f)/.52f,0,1);}
            case SUPER_ROTATE -> {from=TUCK;to=TUCK;}
            case SUPER_DIVE -> {from=TUCK;to=DIVE;}
            case NORMAL_GROUND_SLAM -> {from=CARRY;to=DIVE;}
            case IMPACT -> {from=DIVE;to=LANDED;}
            case RECOVERY -> {from=LANDED;to=REACH;}
            default -> {from=REACH;to=REACH;}
        }
        float w=(float)BodyslamTimeline.smooth(u);
        float[] a=new float[from.length];
        for(int i=0;i<a.length;i++)a[i]=Mth.lerp(w,from[i],to[i]);
        float weight=state.postureEnds()==0?1:Mth.clamp((float)(state.postureEnds()-clock)/5,0,1);
        return new Frame(phase,a,weight,0,0,0);
    }

    public static List<ModelPart> parts(PlayerModel<?> model) {
        return List.of(model.body, model.head, model.rightArm, model.leftArm, model.rightLeg, model.leftLeg,
                model.hat, model.rightSleeve, model.leftSleeve, model.rightPants, model.leftPants, model.jacket);
    }

    public static void apply(PlayerModel<?> model, Frame frame) {
        List<ModelPart> parts = parts(model);
        float[] angles = frame.angles;
        for (int i = 0; i < 6; i++) {
            var part = parts.get(i);
            var bind = part.getInitialPose();
            part.x = Mth.lerp(frame.weight, part.x, bind.x);
            part.y = Mth.lerp(frame.weight, part.y, bind.y);
            part.z = Mth.lerp(frame.weight, part.z, bind.z);
            part.xRot = Mth.rotLerp(frame.weight, part.xRot * Mth.RAD_TO_DEG, angles[i * 3]) * Mth.DEG_TO_RAD;
            part.yRot = Mth.rotLerp(frame.weight, part.yRot * Mth.RAD_TO_DEG, angles[i * 3 + 1]) * Mth.DEG_TO_RAD;
            part.zRot = Mth.rotLerp(frame.weight, part.zRot * Mth.RAD_TO_DEG, angles[i * 3 + 2]) * Mth.DEG_TO_RAD;
        }
        var chest = model.body;
        var bend = new Quaternionf().rotationZYX(chest.zRot, chest.yRot, chest.xRot);
        float hip = model.rightLeg.getInitialPose().y - chest.getInitialPose().y;
        // The torso cube starts at the shoulder. Anchor its opposite end to the
        // leg pivots so a heavy forward bend moves the chest without opening the waist.
        var rotatedHip = new Vector3f(0, hip, 0).rotate(bend);
        float oldX = chest.x, oldY = chest.y, oldZ = chest.z;
        chest.setPos(oldX - rotatedHip.x, oldY + hip - rotatedHip.y, oldZ - rotatedHip.z);
        for (var limb : List.of(model.head, model.rightArm, model.leftArm)) {
            var pivot = new Vector3f(limb.x - oldX, limb.y - oldY, limb.z - oldZ).rotate(bend);
            limb.setPos(chest.x + pivot.x, chest.y + pivot.y, chest.z + pivot.z);
        }
        // Keep the lower of the two soles planted during the step, crouch and landing.
        float sole = Math.max(lowestSole(model.rightLeg), lowestSole(model.leftLeg));
        float correction = Mth.clamp(model.rightLeg.getInitialPose().y + 12 - sole, -2, 5) * frame.floorContact;
        for (int i = 0; i < 6; i++) parts.get(i).y += correction;
        model.jacket.copyFrom(model.body);
        model.rightPants.copyFrom(model.rightLeg);
        model.leftPants.copyFrom(model.leftLeg);
        model.hat.copyFrom(model.head);
        model.rightSleeve.copyFrom(model.rightArm);
        model.leftSleeve.copyFrom(model.leftArm);
    }

    private static float lowestSole(ModelPart leg) {
        var orientation = new Quaternionf().rotationZYX(leg.zRot, leg.yRot, leg.xRot);
        float ankle = new Vector3f(0, 12, 0).rotate(orientation).y;
        float soleX = Math.abs(new Vector3f(2, 0, 0).rotate(orientation).y);
        float soleZ = Math.abs(new Vector3f(0, 0, 2).rotate(orientation).y);
        return leg.y + ankle + soleX + soleZ;
    }

    public static void draw(PlayerModel<?> model, Frame frame, com.mojang.blaze3d.vertex.PoseStack stack,
                            com.mojang.blaze3d.vertex.VertexConsumer vertices, int light, int overlay, int tint) {
        apply(model, frame);
        drawPosed(model,frame,stack,vertices,light,overlay,tint);
    }

    public static void drawPosed(PlayerModel<?> model, Frame frame, com.mojang.blaze3d.vertex.PoseStack stack,
                                com.mojang.blaze3d.vertex.VertexConsumer vertices,int light,int overlay,int tint){
        // Use the actual wide/slim skin parts and their equipment pose. Some skin mods submit a
        // pre-baked whole-body mesh that would otherwise replace post-setup ModelPart changes.
        for (var part : parts(model)) {
            float elbow = part == model.rightArm || part == model.rightSleeve ? frame.angles[18]
                    : part == model.leftArm || part == model.leftSleeve ? frame.angles[19] : 0;
            if (!BodyslamElbows.draw(part, elbow * frame.weight, stack, vertices, light, overlay, tint))
                part.render(stack, vertices, light, overlay, tint);
        }
        renderedBodies++;
    }
    private BodyslamRig() {}
}
