package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.network.DimensionCutStatePayload;
import java.util.UUID;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ViewportEvent;

/** Owns only view settings. The server's source-owned freeze retains the actor's position and yaw/pitch. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class DimensionCutCameraController {
    private static UUID activeInstanceId;
    private static DimensionCutStatePayload scene;
    private static CameraType savedType;
    private static float savedYaw, savedPitch;
    private static LocalPlayer savedPlayer;
    private static ClientLevel savedLevel;

    public static UUID activeInstanceId() { return activeInstanceId; }

    static void bind(DimensionCutStatePayload payload) {
        if (payload.instanceId().equals(activeInstanceId)) return;
        release();
        Minecraft mc = Minecraft.getInstance();
        savedType = mc.options.getCameraType();
        savedPlayer = mc.player;
        savedLevel = mc.level;
        savedYaw = savedPlayer.getYRot();
        savedPitch = savedPlayer.getXRot();
        scene = payload;
        activeInstanceId = payload.instanceId();
        mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
    }

    static DimensionCutOrbit.Pose sample(double elapsed) {
        if (scene == null) return null;
        // Reassert the temporary view if the perspective key was pressed during the scene.
        Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK);
        return DimensionCutOrbit.sample(scene.origin().x, scene.origin().y, scene.origin().z,
                scene.yaw(), elapsed, scene.durationTicks());
    }

    static void release() {
        if (activeInstanceId == null) return;
        Minecraft mc = Minecraft.getInstance();
        mc.options.setCameraType(savedType);
        // FOV is an event-local override, so releasing the controller restores the normal FOV pipeline.
        if (savedPlayer == mc.player && savedLevel == mc.level) {
            savedPlayer.setYRot(savedYaw);
            savedPlayer.setXRot(savedPitch);
            savedPlayer.yRotO = savedYaw;
            savedPlayer.xRotO = savedPitch;
        }
        activeInstanceId = null;
        scene = null;
        savedPlayer = null;
        savedLevel = null;
    }

    @SubscribeEvent public static void fov(ViewportEvent.ComputeFov event) {
        if (activeInstanceId != null && event.usedConfiguredFov()) {
            var window = Minecraft.getInstance().getWindow();
            event.setFOV(DimensionCutOrbit.verticalFov((double) window.getWidth() / Math.max(1, window.getHeight())));
        }
    }
    private DimensionCutCameraController() {}
}
