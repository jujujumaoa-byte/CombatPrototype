package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class FirstPersonPose {
    public static long rendered;
    public static long grabLeftArms,grabRightArms,grabRightRecovery;
    public static void armDrawn(HumanoidArm arm,float partial){
        var player=Minecraft.getInstance().player;if(player==null||!ExpansionEffects.grabArms(player.getUUID()))return;
        if(arm==HumanoidArm.LEFT)grabLeftArms++;else{
            grabRightArms++;var extra=ExpansionEffects.EXTRAS.get(player.getUUID());
            if(extra!=null&&!extra.grab&&extra.punchIndex==3&&extra.punchHitAt>=0&&ClientEffects.tick+partial-extra.punchHitAt<=6)grabRightRecovery++;
        }
    }
    public static boolean apply(AbstractClientPlayer player,InteractionHand hand,float partial,PoseStack pose,boolean itemOnly){
        if(!VisualAssets.ready||!VisualConfig.FIRST_PERSON.get()||player!=Minecraft.getInstance().player||!player.isAlive())return false;
        if (RepresentativePose.applyHand(player, hand, pose, itemOnly)) {
            if (!itemOnly) rendered++;
            return true;
        }
        if (RepresentativePose.owns(player)) return false;
        var before = new Matrix4f(pose.last().pose());
        boolean applied = applyLegacy(player, hand, partial, pose, itemOnly);
        RepresentativePose.captureHand(player, hand, itemOnly,
                applied ? before.invert().mul(pose.last().pose()) : new Matrix4f());
        return applied;
    }

    private static boolean applyLegacy(AbstractClientPlayer player, InteractionHand hand, float partial, PoseStack pose,
                                       boolean itemOnly) {
        if (SwordGuardPose.owns(player)) {
            if (itemOnly) return false;
            SwordGuardPose.applyHand(player,hand,pose);
            rendered++;
            return true;
        }
        if (!itemOnly && CsprAxe.applyHand(player, hand, pose)) { rendered++; return true; }
        if (!itemOnly && CsprMelee.applyHand(player, hand, pose)) { rendered++; return true; }
        if (!itemOnly && CsprPreview.applyHand(player, hand, pose)) { rendered++; return true; }
        var sword = ClientEffects.swordPose(player.getUUID(), partial);
        if (sword != null) return !RepresentativePose.suppressesSword(player, ClientEffects.STATES.get(player.getUUID()).sword.token())
                && applySword(player, hand, pose, itemOnly, sword);
        var sample=ClientEffects.pose(player.getUUID(),partial);if(sample==null)return false;
        if (RepresentativePose.suppressesLegacyPose(player, sample)) return false;
        HumanoidArm arm=hand==InteractionHand.MAIN_HAND?player.getMainArm():player.getMainArm().getOpposite();
        boolean physicalGrabArm=ExpansionEffects.grabArms(player.getUUID());
        if(physicalGrabArm)sample=ExpansionEffects.armPose(player.getUUID(),arm==HumanoidArm.LEFT?"left_arm":"right_arm",partial,sample);
        if(!VisualAssets.firstPerson.has(sample.set()))return false;
        var set=VisualAssets.firstPerson.getAsJsonObject(sample.set());var segments=set.getAsJsonObject("segments");
        if(!segments.has(sample.segment()))return false;var segment=segments.getAsJsonObject(sample.segment());
        var keys=segment.getAsJsonObject("keyframes");
        String bone=itemOnly?"held_item":physicalGrabArm?(arm==HumanoidArm.LEFT?"left_arm":"right_arm"):hand==InteractionHand.MAIN_HAND?"right_arm":"left_arm";
        boolean mirrored=physicalGrabArm?GrabArmBinding.mirrored(sample.animation()):player.getMainArm()==HumanoidArm.LEFT;
        if(physicalGrabArm)bone=GrabArmBinding.sourceBone(bone,sample.animation());
        if(itemOnly&&hand!=InteractionHand.MAIN_HAND||!keys.has(bone))return false;
        var tracks=keys.getAsJsonObject(bone);double duration=segment.get("duration_seconds").getAsDouble();
        double time=Math.min(duration,Math.max(0,sample.seconds()));
        float[] position=VisualAssets.fpTrack(tracks.getAsJsonArray("position_px"),time),rotation=VisualAssets.fpTrack(tracks.getAsJsonArray("rotation_deg"),time);
        if(mirrored){position[0]=-position[0];rotation[1]=-rotation[1];rotation[2]=-rotation[2];}
        pose.translate(position[0]/16,position[1]/16,-position[2]/16);
        pose.mulPose(Axis.ZP.rotationDegrees(rotation[2]));pose.mulPose(Axis.YP.rotationDegrees(-rotation[1]));pose.mulPose(Axis.XP.rotationDegrees(-rotation[0]));
        rendered++;return true;
    }
    private static boolean applySword(AbstractClientPlayer player, InteractionHand hand, PoseStack pose,
                                      boolean itemOnly, SwordChargePose.Sample sword) {
        if (itemOnly && hand != InteractionHand.MAIN_HAND || !VisualAssets.firstPerson.has("S02")) return false;
        if (!ClientEffects.isOriginalSword(player)) return false;
        String bone = itemOnly ? "held_item" : hand == InteractionHand.MAIN_HAND ? "right_arm" : "left_arm";
        var segments = VisualAssets.firstPerson.getAsJsonObject("S02").getAsJsonObject("segments");
        var base = new float[6];
        float[] transform = SwordPoseSampler.sample(sword.pose(), base, key -> {
            var phase = key.phase();
            if (phase.segment.startsWith("charge_")) {
                if (itemOnly || hand != InteractionHand.MAIN_HAND) return base;
                // Preserve the deployed charge view-model grip. It now blends into the authored slash.
                float t = (float) key.fraction();
                float weight = phase == SwordChargePose.Phase.CHARGE_START ? t * t * (3 - 2 * t) : 1;
                return aroundWrist(0, (float) Math.toRadians(-8) * weight, 0,
                        .10F * weight, -.04F * weight, -.25F * weight, true);
            }
            if (!segments.has(phase.segment)) return base;
            var segment = segments.getAsJsonObject(phase.segment);
            var keys = segment.getAsJsonObject("keyframes");
            if (!keys.has(bone)) return base;
            var tracks = keys.getAsJsonObject(bone);
            double time = key.fraction() * segment.get("duration_seconds").getAsDouble();
            float[] position = VisualAssets.fpTrack(tracks.getAsJsonArray("position_px"), time);
            float[] rotation = VisualAssets.fpTrack(tracks.getAsJsonArray("rotation_deg"), time);
            // Bind the authored offsets around the wrist in the equipped view model. Rotating
            // this entire pose around the camera moves the hilt out of the frame before the strike.
            float angleScale = itemOnly ? .65F : 1;
            float positionScale = .45F / 16;
            return aroundWrist((float) Math.toRadians(-rotation[0]) * angleScale,
                    (float) Math.toRadians(-rotation[1]) * angleScale,
                    (float) Math.toRadians(rotation[2]) * angleScale,
                    position[0] * positionScale, position[1] * positionScale,
                    -position[2] * positionScale, !itemOnly);
        });
        // Retain ordinary off-hand visibility throughout the charged sequence.
        if (sword.left()) {
            transform[1] = -transform[1];
            transform[2] = -transform[2];
            transform[3] = -transform[3];
        }
        if (transform == base || hand != InteractionHand.MAIN_HAND && player.getOffhandItem().isEmpty()) return false;
        pose.translate(transform[3], transform[4], transform[5]);
        pose.mulPose(Axis.ZP.rotation(transform[2]));
        pose.mulPose(Axis.YP.rotation(transform[1]));
        pose.mulPose(Axis.XP.rotation(transform[0]));
        rendered++;
        return true;
    }

    private static float[] aroundWrist(float pitch, float yaw, float roll, float x, float y, float z, boolean arm) {
        if (arm) {
            // Vanilla's equipped, unswung main-hand translation in ItemInHandRenderer.
            var wrist = new Vector3f(.56F, -.52F, -.72F);
            var rotated = new Quaternionf().rotationZYX(roll, yaw, pitch).transform(new Vector3f(wrist));
            x += wrist.x - rotated.x;
            y += wrist.y - rotated.y;
            z += wrist.z - rotated.z;
        }
        return new float[]{pitch, yaw, roll, x, y, z};
    }

    private FirstPersonPose(){}
}
