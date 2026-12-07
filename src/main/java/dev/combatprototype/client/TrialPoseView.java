package dev.combatprototype.client;
import dev.combatprototype.network.TrialPose;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.world.entity.LivingEntity;
public final class TrialPoseView {
    private static final java.util.Map<LivingEntity,TrialPose> poses=new java.util.WeakHashMap<>();
    public static java.util.function.BiConsumer<LivingEntity,Integer> stepSound=(actor,kind)->{};
    public static java.util.function.Predicate<LivingEntity> articulatedStep=actor->false;
    static void receive(TrialPose pose){
        var level=Minecraft.getInstance().level;
        if(level==null||!level.dimension().location().equals(pose.dimension()))return;
        for(var entity:level.entitiesForRendering()) if(entity instanceof LivingEntity living && entity.getUUID().equals(pose.actor())){
            if(pose.kind()==0)poses.remove(living);else poses.put(living,pose);
            stepSound.accept(living,pose.kind());
            break;
        }
    }
    public record Motion(String clip,double seconds) {}
    public static Motion motion(LivingEntity actor,float partial){
        var pose=poses.get(actor);if(pose==null)return null;
        float tick=actor.level().getGameTime()-pose.start()+partial;
        if(tick<0)return null;
        String name=switch(pose.kind()){
            case TrialPose.RIB_REACH -> "susanoo_reach";
            case TrialPose.EYE_WINDUP -> "amaterasu_cover";
            case TrialPose.EYE_RELEASE -> "amaterasu_release";
            case TrialPose.FIRE_WINDUP -> "fireball_gather";
            case TrialPose.FIRE_RELEASE -> "fireball_release";
            case 2 -> "charge_step_l";
            case 3 -> "charge_step_r";
            default -> null;
        };
        if(name==null || tick>(pose.kind()<4?6:pose.kind()==TrialPose.EYE_WINDUP||pose.kind()==TrialPose.FIRE_WINDUP?12:9))return null;
        return new Motion(name,tick/20);
    }
    public static void apply(HumanoidModel<?> model,LivingEntity actor,float age){
        var pose=poses.get(actor);if(pose==null)return;
        float tick=actor.level().getGameTime()-pose.start()+net.minecraft.util.Mth.frac(age);
        if(pose.kind()>=TrialPose.RIB_REACH || pose.kind()>=2 && articulatedStep.test(actor)){
            int length=pose.kind()==TrialPose.EYE_WINDUP || pose.kind()==TrialPose.FIRE_WINDUP?12:pose.kind()>=4?9:6;
            if(tick>length)poses.remove(actor);
            return;
        }
        int duration=pose.kind()==1?8:4;
        if(tick>=duration){poses.remove(actor);return;}
        float phase=Math.clamp(tick/duration,0,1);
        if(pose.kind()==1){model.rightArm.xRot-=.7f;model.rightArm.yRot-=.65f;model.body.yRot+=.2f;}
        else {
            boolean left = pose.kind() == 2;
            float leading = stepArc(phase / .7F) * .42F;
            float trailing = stepArc((phase - .3F) / .7F) * .23F;
            float leftRoll = left ? -leading : trailing;
            float rightRoll = left ? -trailing : leading;
            model.leftLeg.zRot += leftRoll;
            model.rightLeg.zRot += rightRoll;
            if (model instanceof net.minecraft.client.model.PlayerModel<?> playerModel) {
                playerModel.leftPants.zRot += leftRoll;
                playerModel.rightPants.zRot += rightRoll;
            }
        }
    }
    private static float stepArc(float progress) {
        return (float) Math.sin(Math.PI * Math.clamp(progress, 0F, 1F));
    }
    private TrialPoseView(){}
}
