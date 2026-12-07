package dev.combatprototype.visuals.client;

import com.zigythebird.playeranim.animation.PlayerAnimResources;
import com.zigythebird.playeranim.animation.PlayerAnimationController;
import com.zigythebird.playeranim.animation.PlayerAnimManager;
import com.zigythebird.playeranim.api.PlayerAnimationAccess;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.zigythebird.playeranimcore.bones.PlayerAnimBone;
import com.zigythebird.playeranimcore.animation.layered.modifier.MirrorModifier;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import com.zigythebird.playeranimcore.api.firstPerson.FirstPersonMode;
import com.zigythebird.playeranimcore.enums.PlayState;
import dev.combatprototype.visuals.VisualsMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/** Explicit solo rehearsal. This layer neither listens for combat input nor sends a packet. */
@EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT)
public final class CsprPreview {
    private CsprPreview() {}
    private static PlayerAnimManager manager;
    private static PlayerAnimationController layer;
    private static LocalPlayer owner;
    private static int until;
    private static boolean axe;

    @SubscribeEvent public static void commands(RegisterClientCommandsEvent event) {
        var root = Commands.literal("csprpreview");
        for (String name : new String[]{"punch", "axe"}) {
            root.then(Commands.literal(name).executes(ctx -> {
                if (play(name)) return 1;
                ctx.getSource().sendFailure(Component.literal("CSPR: preview needs an idle player in a local world and a loaded clip."));
                return 0;
            }));
        }
        event.getDispatcher().register(root);
    }

    private static boolean idle(LocalPlayer p) {
        return p != null && p.isAlive() && !p.isSpectator() && !p.isUsingItem()
                && ClientEffects.pose(p.getUUID(), 0) == null && ClientEffects.swordPose(p.getUUID(), 0) == null;
    }

    public static boolean play(String name) {
        var mc = Minecraft.getInstance();
        String clip = switch (name) {case "punch" -> "cspr_heavy_punch"; case "axe" -> "cspr_axe_chop"; default -> null;};
        if (clip == null || mc.getSingleplayerServer() == null || !idle(mc.player)) return false;
        var id = ResourceLocation.fromNamespaceAndPath("combatprototype_cspr", clip);
        if (PlayerAnimResources.getAnimation(id) == null) return false;
        clear();
        var controller = new PlayerAnimationController(mc.player, (a, d, s) -> PlayState.STOP);
        // Keep vanilla's viewmodel. Rendering the full PAL body puts its head through the eye camera.
        controller.setFirstPersonMode(FirstPersonMode.DISABLED);
        followMainHand(controller, mc.player);
        if (!controller.triggerAnimation(id)) return false;
        axe = name.equals("axe");
        owner = mc.player;
        manager = PlayerAnimationAccess.getPlayerAnimManager(owner);
        layer = controller;
        manager.addAnimLayer(8090, layer);
        until = owner.tickCount + (name.equals("punch") ? 19 : 23) + 2;
        return true;
    }

    /** CSPR is authored right-handed. Use the rendered actor's synchronized hand for both local and remote players. */
    static void followMainHand(PlayerAnimationController controller, AbstractClientPlayer actor) {
        controller.addModifierLast(new MirrorModifier() {
            @Override public PlayerAnimBone get3DTransform(PlayerAnimBone bone) {
                enabled = actor.getMainArm() == HumanoidArm.LEFT;
                return super.get3DTransform(bone);
            }
        });
    }

    static boolean applyHand(AbstractClientPlayer player, InteractionHand hand, PoseStack pose) {
        if (layer == null || player != owner || !idle(owner)) return false;
        return wrist(layer,player,hand,pose,axe);
    }

    static boolean wrist(PlayerAnimationController layer, AbstractClientPlayer player, InteractionHand hand, PoseStack pose, boolean axe) {
        return wrist(layer,player,hand,pose,axe,false);
    }

    static boolean wrist(PlayerAnimationController layer, AbstractClientPlayer player, InteractionHand hand,
                         PoseStack pose, boolean weapon, boolean guarding) {
        boolean brace = guarding && hand == InteractionHand.MAIN_HAND;
        boolean right = (hand == InteractionHand.MAIN_HAND) == (player.getMainArm() == HumanoidArm.RIGHT);
        var bone = layer.get3DTransform(new PlayerAnimBone(right ? "right_arm" : "left_arm"));
        var item = layer.get3DTransform(new PlayerAnimBone(right ? "right_item" : "left_item"));
        float elbow = bone.bend * (right ? -1f : 1f);
        float pitch = -bone.rotX * (weapon ? .35f : .27f), yaw = -bone.rotY * .52f, roll = bone.rotZ * (brace ? 1.15f : .54f);
        double sign = right ? 1 : -1;
        double reach = Math.min(1, Math.max(0, -bone.rotX / 1.74));
        // Move and rotate around the equipped wrist instead of around the camera. The item
        // follows the hand once, so do not repeat this transform when rendering the axe itself.
        pose.translate(sign * (.56 - (brace ? .36 : .18) * reach), -.52 + (brace ? .25 : weapon ? .19 : .13) * reach, -.72 - (weapon ? .13 : .35) * reach);
        pose.mulPose(Axis.ZP.rotation(roll)); pose.mulPose(Axis.YP.rotation(yaw)); pose.mulPose(Axis.XP.rotation(pitch));
        pose.translate(0,.285,0);
        pose.mulPose(Axis.XP.rotation(elbow*.72f));
        pose.translate(0,-.285,0);
        pose.translate(item.positionX/16f,item.positionY/16f,item.positionZ/16f);
        pose.mulPose(Axis.ZP.rotation(-item.rotY)); pose.mulPose(Axis.YP.rotation(-item.rotZ)); pose.mulPose(Axis.XP.rotation(item.rotX));
        pose.translate(-sign * .56, .52, .72);
        return true;
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (owner != null && (Minecraft.getInstance().player != owner || owner.tickCount >= until || !idle(owner))) clear();
    }
    private static void clear() {
        if (layer != null) { manager.removeLayer(layer); layer.stop(); }
        manager = null; layer = null; owner = null;
    }
}
