package dev.combatprototype.client.bodyslam;

import com.mojang.math.Axis;
import dev.combatprototype.CombatMod;
import dev.combatprototype.client.ClientBodyslamState;
import dev.combatprototype.ultimate.BodyslamTimeline.Phase;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

/** Same skin and keyframes as the world rig, sampled in a compact two-hand viewmodel. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class BodyslamFirstPerson {
    @SubscribeEvent public static void followImpact(ViewportEvent.ComputeCameraAngles event) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || event.getCamera().isDetached() || event.getCamera().getEntity() != mc.player) return;
        var cast = ClientBodyslamState.caster(mc.player);
        if (cast == null) return;
        var frame = BodyslamRig.sample(cast, (float)event.getPartialTick());
        if (frame == null) return;
        float amount = switch (frame.phase()) {
            case NORMAL_GROUND_SLAM, IMPACT, RECOVERY -> Math.max(0, frame.angles()[0]) * frame.weight() * 0.65F;
            case SUPER_DIVE -> 26 + frame.rootPitch();
            default -> 0;
        };
        if (BodyslamRig.newPoses()) {
            if (frame.phase() == Phase.RECOVERY) amount = 0;
            amount = Math.min(amount, frame.phase() == Phase.SUPER_DIVE ? 34 : 20);
        }
        event.setPitch(Mth.clamp(event.getPitch() + amount, -90, 90));
    }
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void renderHands(RenderHandEvent event) {
        var mc = Minecraft.getInstance();
        var actor = mc.player;
        var camera = mc.gameRenderer.getMainCamera();
        if (actor == null || actor.isInvisible() || camera.isDetached() || camera.getEntity() != actor) return;
        var cast = ClientBodyslamState.caster(actor);
        var frame = BodyslamRig.sample(cast, event.getPartialTick());
        if (frame == null || !(mc.getEntityRenderDispatcher().getRenderer(actor) instanceof PlayerRenderer renderer)) return;
        event.setCanceled(true);
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        var model = renderer.getModel();
        var texture = actor.getSkin().texture();
        var solid = RenderType.entitySolid(texture);
        var overlay = RenderType.entityTranslucent(texture);
        for (int i = 0; i <= 1; i++) {
            boolean right = i == 0;
            float side = right ? 1 : -1;
            int bone = right ? 6 : 9;
            var arm = right ? model.rightArm : model.leftArm;
            var sleeve = right ? model.rightSleeve : model.leftSleeve;
            var old = arm.storePose();
            var oldSleeve = sleeve.storePose();
            var stack = event.getPoseStack();
            float lift = Math.max(0, -frame.angles()[bone] / 180) * frame.weight();
            float pitch = frame.phase() == Phase.IMPACT || frame.phase() == Phase.NORMAL_GROUND_SLAM
                    ? Mth.clamp(frame.angles()[0] / 45, 0, 1) : 0;
            stack.pushPose();
            try {
                stack.translate(side * (0.37 - lift * 0.06), -0.51 + lift * 0.43 - pitch * 0.24, -0.70 - lift * 0.18);
                stack.mulPose(Axis.YP.rotationDegrees(side * (17 - frame.angles()[bone + 1] * 0.56F)));
                stack.mulPose(Axis.XP.rotationDegrees(70 - lift * 128 + pitch * 42));
                stack.mulPose(Axis.ZP.rotationDegrees(side * -12 + frame.angles()[bone + 2] * 0.35F));
                stack.scale(0.78F, -0.78F, -0.78F);
                arm.setPos(0, 0, 0);
                arm.xRot = arm.yRot = arm.zRot = 0;
                sleeve.copyFrom(arm);
                arm.render(stack, event.getMultiBufferSource().getBuffer(solid), event.getPackedLight(), OverlayTexture.NO_OVERLAY);
                if (actor.isModelPartShown(right ? net.minecraft.world.entity.player.PlayerModelPart.RIGHT_SLEEVE
                        : net.minecraft.world.entity.player.PlayerModelPart.LEFT_SLEEVE))
                    sleeve.render(stack, event.getMultiBufferSource().getBuffer(overlay), event.getPackedLight(), OverlayTexture.NO_OVERLAY);
            } finally {
                arm.loadPose(old);
                sleeve.loadPose(oldSleeve);
                stack.popPose();
            }
            BodyslamRig.renderedHands++;
        }
    }
    private BodyslamFirstPerson() {}
}
