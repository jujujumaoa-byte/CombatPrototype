package dev.combatprototype.visuals.presentation;

import com.zigythebird.playeranim.animation.PlayerAnimManager;
import com.zigythebird.playeranim.api.PlayerAnimationAccess;
import com.zigythebird.playeranimcore.animation.AnimationData;
import com.zigythebird.playeranimcore.animation.layered.IAnimation;
import com.zigythebird.playeranimcore.bones.PlayerAnimBone;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

final class AwakeningPose implements IAnimation {
    static final int START = 4;
    static final int END = 12;
    private final LocalPlayer player;
    private final PlayerAnimManager manager;
    private final long startedAt;
    private float strength;

    AwakeningPose(LocalPlayer player, long startedAt) {
        this.player = player;
        this.startedAt = startedAt;
        manager = PlayerAnimationAccess.getPlayerAnimManager(player);
        manager.addAnimLayer(8200, this);
    }

    @Override
    public boolean isActive() {
        var mc = Minecraft.getInstance();
        long age = Ticket16Options.tick() - startedAt;
        if (age < START || age >= END || mc.player != player || !player.isAlive() || !Ticket16Options.pose()
                || mc.getCameraEntity() != player || mc.options.getCameraType().isFirstPerson() || mc.screen != null
                || player.isPassenger() || player.isVisuallySwimming() || player.isFallFlying() || player.isCrouching()
                || player.isUsingItem() || player.swinging || !player.onGround()
                || mc.options.keyAttack.isDown() || mc.options.keyUse.isDown() || mc.options.keyJump.isDown()
                || mc.options.keyUp.isDown() || mc.options.keyDown.isDown()
                || mc.options.keyLeft.isDown() || mc.options.keyRight.isDown() || mc.options.keyShift.isDown()
                || player.input.forwardImpulse != 0F || player.input.leftImpulse != 0F
                || player.getDeltaMovement().horizontalDistanceSqr() >= .0075) return false;
        for (var entry : manager.getLayers()) {
            var layer = entry.right();
            if (layer != this && layer.isActive()) return false;
        }
        return true;
    }

    @Override
    public void setupAnim(AnimationData data) {
        float age = Ticket16Options.tick() - startedAt + data.getPartialTick();
        strength = smooth((age - START) / 3F) * (1F - smooth((age - 8F) / (END - 8F)));
    }

    @Override
    public PlayerAnimBone get3DTransform(PlayerAnimBone bone) {
        return switch (bone.getName()) {
            case "head" -> bone.addRot(-.13F * strength, 0, 0);
            case "body" -> bone.addRot(-.055F * strength, 0, 0);
            case "left_arm" -> bone.addRot(-.21F * strength, 0, .10F * strength);
            case "right_arm" -> bone.addRot(-.21F * strength, 0, -.10F * strength);
            default -> bone;
        };
    }

    void detach() {
        manager.removeLayer(this);
    }

    static float smooth(float value) {
        float t = Math.clamp(value, 0F, 1F);
        return t * t * (3F - 2F * t);
    }
}
