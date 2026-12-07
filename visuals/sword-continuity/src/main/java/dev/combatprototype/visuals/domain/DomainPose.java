package dev.combatprototype.visuals.domain;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;

public final class DomainPose {
    public static boolean firstPerson(AbstractClientPlayer actor, InteractionHand hand, float partial, PoseStack stack) {
        if (actor != Minecraft.getInstance().player || !actor.getItemInHand(hand).isEmpty()) return false;
        var sign = DomainPresentation.sign(actor, partial);
        if (sign == null) return false;
        var arm = hand == InteractionHand.MAIN_HAND ? actor.getMainArm() : actor.getMainArm().getOpposite();
        if (!sign.garden() && arm != HumanoidArm.RIGHT) return false;
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;
        float weight = sign.weight();
        stack.translate(-side * .25 * weight, .21 * weight, .022 * weight);
        stack.mulPose(Axis.ZP.rotationDegrees(side * (sign.garden() ? -27 : -19) * weight));
        stack.mulPose(Axis.XP.rotationDegrees((sign.garden() ? -12 : -23) * weight));
        return true;
    }

    public static void player(PlayerModel<?> model, LivingEntity actor, float partial) {
        if (!actor.getMainHandItem().isEmpty()) return;
        var sign = DomainPresentation.sign(actor, partial);
        if (sign == null) return;
        boolean right = !sign.garden() || actor.getMainArm() == HumanoidArm.RIGHT;
        var main=right ? model.rightArm : model.leftArm;
        if(!sign.garden()) {
            main.x=Mth.lerp(sign.weight(),main.x,main.getInitialPose().x-1.05f);
            main.z=Mth.lerp(sign.weight(),main.z,main.getInitialPose().z-.65f);
        }
        arm(main, right ? 1 : -1, sign);
        if (actor.getOffhandItem().isEmpty()){
            var supporting=right?model.leftArm:model.rightArm;
            if(sign.garden())arm(supporting,right?-1:1,sign);
            else{
                supporting.xRot=Mth.lerp(sign.weight(),supporting.xRot,10*Mth.DEG_TO_RAD);
                supporting.zRot=Mth.lerp(sign.weight(),supporting.zRot,(right?-8:8)*Mth.DEG_TO_RAD);
            }
        }
        model.rightSleeve.copyFrom(model.rightArm);
        model.leftSleeve.copyFrom(model.leftArm);
    }

    private static void arm(ModelPart arm, int side, DomainPresentation.Sign sign) {
        arm.xRot = Mth.lerp(sign.weight(), arm.xRot, (sign.garden() ? -48F : -65F)*Mth.DEG_TO_RAD);
        arm.yRot = Mth.lerp(sign.weight(), arm.yRot, side * (sign.garden() ? -28F : -9F)*Mth.DEG_TO_RAD);
        arm.zRot = Mth.lerp(sign.weight(), arm.zRot, side * (sign.garden() ? 18F : 22F)*Mth.DEG_TO_RAD);
    }

    private DomainPose() {}
}
