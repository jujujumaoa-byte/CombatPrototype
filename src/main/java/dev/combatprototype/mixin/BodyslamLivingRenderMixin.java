package dev.combatprototype.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.combatprototype.client.ClientBodyslamState;
import dev.combatprototype.client.bodyslam.BodyslamRig;
import dev.combatprototype.client.bodyslam.BodyslamFloorContact;
import dev.combatprototype.ultimate.BodyslamTimeline;
import java.util.List;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntityRenderer.class)
abstract class BodyslamLivingRenderMixin<T extends LivingEntity, M extends EntityModel<T>> {
    @Shadow protected M model;
    @Unique private BodyslamFloorContact combatprototype$floor;
    @Unique private BodyslamRig.Frame combatprototype$rigFrame;

    @WrapMethod(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V")
    private void combatprototype$renderCast(T entity, float yaw, float partial, PoseStack stack, MultiBufferSource buffers,
                                          int light, Operation<Void> original) {
        var target = ClientBodyslamState.target(entity);
        var caster = ClientBodyslamState.caster(entity);
        var frame = BodyslamRig.sample(caster, partial);
        if (frame == null && target == null) {
            original.call(entity, yaw, partial, stack, buffers, light);
            return;
        }
        if (target != null && BodyslamRig.newPoses()) frame = BodyslamRig.sampleVictim(target, partial);
        var parts = model instanceof PlayerModel<?> player && frame != null ? BodyslamRig.parts(player) : List.<net.minecraft.client.model.geom.ModelPart>of();
        List<PartPose> previous = parts.stream().map(net.minecraft.client.model.geom.ModelPart::storePose).toList();
        var previousFloor=combatprototype$floor;
        combatprototype$floor=null;
        var previousFrame = combatprototype$rigFrame;
        combatprototype$rigFrame = frame;
        stack.pushPose();
        try {
            if (target != null) {
                var offset = ClientBodyslamState.renderOffset(entity, target, true, partial)
                        .add(ClientBodyslamState.aerialGripOffset(target, partial));
                stack.translate(offset.x, offset.y, offset.z);
                combatprototype$floor=BodyslamFloorContact.sample(entity,target,true,partial,stack,offset.y);
                var pose = ClientBodyslamState.poseState(target, partial);
                double clock = ClientBodyslamState.motionTime(partial);
                double age = clock - pose.phaseStarted();
                float t = (float)BodyslamTimeline.smooth(age / pose.timing().length(pose.branch(), pose.phase()));
                float tilt = switch (pose.phase()) {
                    case STARTUP, GRAB, HEAD_STRIKE -> 0;
                    case TARGET_DOWN -> 90 * t;
                    case SUPER_SHOULDER_CARRY -> Mth.lerp(t, 90, 82);
                    case SUPER_TOSS -> Mth.lerp(t, 82, 180);
                    case SUPER_ASCEND, SUPER_ROTATE -> 180;
                    case SUPER_DIVE -> Mth.lerp(t, 180, 90);
                    default -> target.postureEnds() > 0 && clock >= target.postureEnds() - 5
                            ? 90 * (1 - (float)BodyslamTimeline.smooth((clock - target.postureEnds() + 5) / 5)) : 90;
                };
                if (BodyslamRig.newPoses()) {
                    tilt = BodyslamRig.victimTilt(pose, t, tilt, partial);
                    float bodyYaw = Mth.rotLerp(partial, entity.yBodyRotO, entity.yBodyRot);
                    float facingWeight = target.postureEnds() == 0 ? 1 : Mth.clamp((float)(target.postureEnds() - clock) / 5, 0, 1);
                    float correction = Mth.wrapDegrees(bodyYaw - target.yaw() - 180);
                    stack.mulPose(Axis.YP.rotationDegrees(correction * facingWeight));
                }
                if (tilt != 0) {
                    float height = entity.getDimensions(entity.getPose()).height();
                    boolean theatre=target.timing()==BodyslamTimeline.B;
                    double hip=entity.getType().getDimensions().height()*entity.getScale()*.50;
                    if(theatre)stack.translate(0,hip,0);
                    else stack.translate(0, Math.abs(Mth.sin(tilt * Mth.DEG_TO_RAD)) * height * .15
                            + Math.max(0,-Mth.cos(tilt*Mth.DEG_TO_RAD))*height,0);
                    double spin = target.branch() == BodyslamTimeline.Branch.SUPER
                            ? target.timing().spin(clock - target.started()) : 0;
                    stack.mulPose(Axis.YP.rotationDegrees(-(target.yaw() + (float)spin)));
                    stack.mulPose(Axis.XP.rotationDegrees(tilt));
                    stack.mulPose(Axis.YP.rotationDegrees(target.yaw()));
                    if(theatre)stack.translate(0,-hip,0);
                }
            } else if (frame != null) {
                var offset = ClientBodyslamState.renderOffset(entity, caster, false, partial);
                stack.translate(offset.x, offset.y, offset.z);
                combatprototype$floor=BodyslamFloorContact.sample(entity,caster,false,partial,stack,offset.y);
                stack.mulPose(Axis.YP.rotationDegrees(-frame.rootYaw()));
                float pivot=caster.timing()==BodyslamTimeline.B && frame.rootPitch()!=0?entity.getBbHeight()*.50f:0;
                stack.translate(0,pivot,0);
                stack.mulPose(Axis.XP.rotationDegrees(frame.rootPitch()));
                stack.translate(0,-pivot,0);
            }
            original.call(entity, yaw, partial, stack, buffers, light);
        } finally {
            combatprototype$floor=previousFloor;
            combatprototype$rigFrame = previousFrame;
            for (int i = 0; i < parts.size(); i++) parts.get(i).loadPose(previous.get(i));
            stack.popPose();
        }
    }

    /** Submit the posed skin parts so a replacement mesh cannot override this cast. */
    @WrapOperation(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"))
    private void combatprototype$syncLayerPose(EntityModel<?> model, PoseStack stack, com.mojang.blaze3d.vertex.VertexConsumer vertices,
                                              int light, int overlay, int tint, Operation<Void> original) {
        if (combatprototype$rigFrame != null && model instanceof PlayerModel<?> player) {
            BodyslamRig.apply(player,combatprototype$rigFrame);
            if(combatprototype$floor!=null)combatprototype$floor.plant(model,combatprototype$rigFrame,stack,light,overlay,tint);
            BodyslamRig.drawPosed(player,combatprototype$rigFrame,stack,vertices,light,overlay,tint);
        } else {
            if(combatprototype$floor!=null)combatprototype$floor.plant(model,null,stack,light,overlay,tint);
            original.call(model,stack,vertices,light,overlay,tint);
        }
    }

}
