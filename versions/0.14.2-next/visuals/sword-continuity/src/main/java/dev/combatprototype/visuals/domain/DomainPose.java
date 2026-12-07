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
        if (sign == null || hand == InteractionHand.OFF_HAND && !sign.garden()) return false;
        var arm = hand == InteractionHand.MAIN_HAND ? actor.getMainArm() : actor.getMainArm().getOpposite();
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
        boolean right = actor.getMainArm() == HumanoidArm.RIGHT;
        arm(right ? model.rightArm : model.leftArm, right ? 1 : -1, sign);
        if (sign.garden() && actor.getOffhandItem().isEmpty()) arm(right ? model.leftArm : model.rightArm, right ? -1 : 1, sign);
        model.rightSleeve.copyFrom(model.rightArm);
        model.leftSleeve.copyFrom(model.leftArm);
    }

    private static void arm(ModelPart arm, int side, DomainPresentation.Sign sign) {
        arm.xRot = Mth.lerp(sign.weight(), arm.xRot, sign.garden() ? -1.40F : -1.94F);
        arm.yRot = Mth.lerp(sign.weight(), arm.yRot, side * (sign.garden() ? -.35F : -.29F));
        arm.zRot = Mth.lerp(sign.weight(), arm.zRot, side * (sign.garden() ? -.30F : -.16F));
    }

    private DomainPose() {}
}
