package dev.combatprototype.visuals.client;

import com.zigythebird.playeranimcore.animation.AnimationData;
import com.zigythebird.playeranimcore.animation.layered.IAnimation;
import com.zigythebird.playeranimcore.api.firstPerson.FirstPersonMode;
import com.zigythebird.playeranimcore.bones.PlayerAnimBone;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;


/** One owned PAL layer; other controllers are never removed or globally stopped. */
public final class BoundPlayerAnimation implements IAnimation {
    private final AbstractClientPlayer player;
    private float partial;
    public static long sampledBones;
    public BoundPlayerAnimation(AbstractClientPlayer player){this.player=player;}
    @Override
    public boolean isActive() {
        if (!VisualAssets.ready || CsprMelee.owns(player) || SwordGuardPose.owns(player) || !player.isAlive() || player.isSpectator()
                || !VisualConfig.ANIMATIONS.get() && !VisualConfig.FIRST_PERSON.get()) return false;
        float frame = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        return ClientEffects.swordPose(player.getUUID(), frame) != null || ClientEffects.pose(player.getUUID(), frame) != null;
    }
    @Override public void setupAnim(AnimationData data){partial=data.getPartialTick();}
    @Override public PlayerAnimBone get3DTransform(PlayerAnimBone bone){
        if (!VisualConfig.ANIMATIONS.get()) return bone;
        var sword = ClientEffects.swordPose(player.getUUID(), partial);
        if (sword != null) return swordTransform(bone, sword);
        var sample = ClientEffects.pose(player.getUUID(), partial);
        if (sample == null) return bone;
        String name=bone.getName();
        boolean isDimensionCut=sample.animation()!=null&&sample.animation().startsWith("anim_player_dimension_cut_");
        boolean physicalGrabArm=ExpansionEffects.grabArms(player.getUUID());
        sample=ExpansionEffects.armPose(player.getUUID(),name,partial,sample);
        RigClip clip=VisualAssets.clips.get(sample.animation());if(clip==null)return bone;
        if(name.equals("body")&&!isDimensionCut){bone.updatePosition(0,0,0);bone.updateRotation(0,0,0);return bone;}
        boolean mirror=physicalGrabArm?GrabArmBinding.mirrored(sample.animation()):player.getMainArm()==net.minecraft.world.entity.HumanoidArm.LEFT;
        String lookupName=(name.equals("body")&&isDimensionCut)?"torso":name;
        String source=mirror?switch(lookupName){case "right_arm"->"left_arm";case "left_arm"->"right_arm";case "left_item"->"right_item";case "right_item"->"left_item";case "right_leg"->"left_leg";case "left_leg"->"right_leg";default->lookupName;}:lookupName;
        float[] v=clip.bone(source,sample.seconds());
        if(v==null&&name.equals("body"))v=clip.bone("body",sample.seconds());
        if(v==null)return bone;
        if(mirror){v[1]=-v[1];v[2]=-v[2];v[3]=-v[3];}
        sampledBones++;
        if(name.equals("head")||name.endsWith("_leg")||(name.equals("body")&&isDimensionCut)){
            bone.positionX+=v[3];bone.positionY+=v[4];bone.positionZ+=v[5];bone.rotX+=v[0];bone.rotY+=v[1];bone.rotZ+=v[2];
        }else{bone.updatePosition(v[3],v[4],v[5]);bone.updateRotation(v[0],v[1],v[2]);}
        bone.bend=0;return bone;
    }
    private PlayerAnimBone swordTransform(PlayerAnimBone bone, SwordChargePose.Sample sword) {
        String name = bone.getName();
        // The catalog's torso is already baked into the per-part tracks. Keep the PAL renderer
        // root neutral (as in the original sword clips) so this turn isn't applied twice.
        boolean modelRoot = name.equals("body");
        boolean item = name.endsWith("_item");
        if (item && (!ClientEffects.isOriginalSword(player) || name.equals("left_item") != sword.left())) return bone;
        String source = name;
        if (sword.left()) source = switch (source) {
            case "right_arm" -> "left_arm";
            case "left_arm" -> "right_arm";
            case "right_item" -> "left_item";
            case "left_item" -> "right_item";
            case "right_leg" -> "left_leg";
            case "left_leg" -> "right_leg";
            default -> source;
        };
        String channel = source;
        float[] base = {bone.rotX, bone.rotY, bone.rotZ, bone.positionX, bone.positionY, bone.positionZ};
        float[] value = SwordPoseSampler.sample(sword.pose(), base, key -> {
            if (modelRoot) return new float[6];
            var clip = VisualAssets.clips.get("anim_player_" + sword.branch().clip(key.phase()));
            var frame = clip == null ? null : clip.bone(channel, clip.duration * key.fraction());
            if (frame == null) return null;
            if (item) {
                if (key.phase().segment.startsWith("charge_")) return null;
                var strike = VisualAssets.clips.get("anim_player_" + sword.branch().clip(SwordChargePose.Phase.SLASH));
                float[] first = strike == null ? null : strike.bone(channel, 0);
                if (first != null) {
                    // Preserve the deployed grip and the relative wrist movement in the source.
                    float weight = key.phase() == SwordChargePose.Phase.RECOVER ? (float) (1 - key.fraction()) : 1;
                    for (int i = 0; i < frame.length; i++) frame[i] -= first[i] * weight;
                }
            }
            if (sword.left()) {
                frame[1] = -frame[1];
                frame[2] = -frame[2];
                frame[3] = -frame[3];
            }
            if (item || name.equals("head") || name.endsWith("_leg")) {
                for (int i = 0; i < frame.length; i++) frame[i] += base[i];
            }
            return frame;
        });
        if (value == base) return bone;
        bone.updateRotation(value[0], value[1], value[2]);
        bone.updatePosition(value[3], value[4], value[5]);
        bone.bend = 0;
        sampledBones++;
        return bone;
    }

    // Keep the vanilla FP pipeline, with the independent supplied view-model offsets in our scoped hook.
    @Override public FirstPersonMode getFirstPersonMode(){return FirstPersonMode.DISABLED;}
}
