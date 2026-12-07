package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.combatprototype.client.CombatClient;
import dev.combatprototype.network.PerfectDodgePresentationPayload;
import dev.combatprototype.network.RedEyePresentationPayload;
import dev.combatprototype.visuals.VisualsMod;
import dev.combatprototype.visuals.presentation.Ticket16Options;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;

@EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT)
public final class WorldCombatCues {
    public interface WarningModelPart {
        Map<String, ModelPart> combatprototype$warningChildren();
        List<ModelPart.Cube> combatprototype$warningCubes();
    }

    private static final class Warning {
        final UUID uuid;
        final long serverExpiry;
        final long clientExpiry;
        RedEyeModel.Rendered rendered;

        Warning(UUID uuid, long serverExpiry, long clientExpiry) {
            this.uuid = uuid;
            this.serverExpiry = serverExpiry;
            this.clientExpiry = clientExpiry;
        }

        boolean expired(long gameTime) {
            return serverExpiry <= gameTime || clientExpiry <= cueTick;
        }
    }

    private record DodgeWindow(UUID uuid, long started, long expires) {}

    private static final Map<Integer, Warning> warnings = new HashMap<>();
    private static final Map<Integer, DodgeWindow> dodgeWindows = new HashMap<>();
    private static ClientLevel level;
    private static long cueTick;
    private static boolean collectingWarnings;

    @SubscribeEvent
    public static void client(FMLClientSetupEvent event) {
        RedEyePresentationPayload.clientReceiver = WorldCombatCues::receiveWarning;
        PerfectDodgePresentationPayload.clientReceiver = payload -> perfectDodge(payload.dimension(), payload.entityId(),
                payload.entityUuid(), payload.windowStarted(), payload.position(), payload.yaw());
    }

    @SubscribeEvent
    public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> clear());
    }

    private static boolean accepts(ResourceLocation dimension) {
        var current = Minecraft.getInstance().level;
        if (current != level) {
            clear();
            level = current;
        }
        return level != null && level.dimension().location().equals(dimension);
    }

    private static void receiveWarning(RedEyePresentationPayload payload) {
        if (!accepts(payload.dimension())) return;
        int id = payload.entityId();
        var warning = warnings.get(id);
        boolean matches = warning != null && warning.uuid.equals(payload.entityUuid());
        if (!payload.warning()) {
            if (matches) warnings.remove(id);
            return;
        }
        int remaining = payload.remainingTicks(level.getGameTime());
        if (remaining <= 0) return;
        var entity = level.getEntity(id);
        if (entity != null && (!(entity instanceof LivingEntity) || !entity.isAlive() || !entity.getUUID().equals(payload.entityUuid()))) return;
        if (!matches || warning.serverExpiry < payload.expiresAt()) {
            warnings.put(id, new Warning(payload.entityUuid(), payload.expiresAt(), cueTick + remaining));
        }
        if (CombatClient.claimRedEyeWarningAudio(payload, level) && Ticket16Options.cuesAudio()) {
            Foley.play("eye_glint", payload.eyePosition(), .68F, .96F);
        }
    }

    static void perfectDodge(ResourceLocation dimension, int id, UUID uuid, long windowStarted, Vec3 origin, float yaw) {
        if (!accepts(dimension) || windowStarted < 0 || !Double.isFinite(origin.lengthSqr()) || !Float.isFinite(yaw)) return;
        if (!(level.getEntity(id) instanceof AbstractClientPlayer actor) || !actor.isAlive() || !actor.getUUID().equals(uuid)) return;
        var previous = dodgeWindows.get(id);
        if (previous != null && previous.uuid.equals(uuid) && previous.started >= windowStarted) return;
        dodgeWindows.put(id, new DodgeWindow(uuid, windowStarted, cueTick + 40));

        CombatAccents.perfect++;
        if (Ticket16Options.cuesAudio()) {
            Vec3 graze = origin.add(0, actor.getBbHeight() * .58, 0).add(Vec3.directionFromRotation(0, yaw).scale(.22));
            Foley.play("slip_pass", graze, .42F, 1.32F);
        }
        if (Ticket16Options.particles()) OriginAfterimage.leavePerfect(actor, origin);
    }

    public static void renderModel(LivingEntity entity, EntityModel<?> model, Runnable drawModel) {
        var warning = collectingWarnings && entity.level() == level && entity.isAlive() && !entity.isInvisible()
                ? warnings.get(entity.getId()) : null;
        if (warning == null || warning.expired(level.getGameTime()) || !warning.uuid.equals(entity.getUUID())) {
            drawModel.run();
            return;
        }
        var rendered = RedEyeModel.captureModel(entity.getType(), model, drawModel);
        if (warning.rendered == null) warning.rendered = rendered;
    }

    public static void captureWarningPart(ModelPart part, PoseStack.Pose pose) {
        RedEyeModel.capturePart(part, pose);
    }

    @SubscribeEvent
    public static void renderWarnings(RenderLevelStageEvent event) {
        var minecraft = Minecraft.getInstance();
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            collectingWarnings = level != null && minecraft.level == level;
            for (var warning : warnings.values()) warning.rendered = null;
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        collectingWarnings = false;
        if (level == null || minecraft.level != level || warnings.isEmpty()) return;

        var camera = event.getCamera();
        var buffers = minecraft.renderBuffers().bufferSource();
        var view = event.getModelViewMatrix();
        var cueType = RenderType.debugStructureQuads();
        boolean strong = Ticket16Options.strongLight();
        boolean rendered = false;
        for (var entry : warnings.entrySet()) {
            var warning = entry.getValue();
            if (warning.expired(level.getGameTime())) continue;
            var entity = level.getEntity(entry.getKey());
            if (!(entity instanceof LivingEntity) || !warning.uuid.equals(entity.getUUID()) || !entity.isAlive() || entity.isInvisible()
                    || entity == camera.getEntity() && !camera.isDetached()) continue;

            if (warning.rendered != null) {
                warning.rendered.draw(view, camera.rotation(), buffers.getBuffer(cueType), strong);
                rendered = true;
                continue;
            }
            if (entity.distanceToSqr(camera.getPosition()) > 48 * 48
                    || !event.getFrustum().isVisible(entity.getBoundingBox().inflate(.2))) continue;

            float partial = event.getPartialTick().getGameTimeDeltaPartialTick(!level.tickRateManager().isEntityFrozen(entity));
            Vec3 at = new Vec3(
                    Mth.lerp(partial, entity.xOld, entity.getX()),
                    Mth.lerp(partial, entity.yOld, entity.getY()) + entity.getBbHeight() + .13,
                    Mth.lerp(partial, entity.zOld, entity.getZ())).subtract(camera.getPosition());
            var pose = new Matrix4f(view).translate((float) at.x, (float) at.y, (float) at.z).rotate(camera.rotation());
            RedEyeModel.drawMarker(pose, buffers.getBuffer(cueType));
            rendered = true;
        }
        if (rendered) buffers.endBatch(cueType);
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var minecraft = Minecraft.getInstance();
        if (level != minecraft.level) clear();
        if (level == null) return;
        if (!minecraft.isPaused() && level.tickRateManager().runsNormally()) cueTick++;
        long now = level.getGameTime();
        dodgeWindows.values().removeIf(window -> window.expires <= cueTick);
        warnings.entrySet().removeIf(entry -> {
            var warning = entry.getValue();
            if (warning.expired(now)) return true;
            var entity = level.getEntity(entry.getKey());
            return entity != null && (!(entity instanceof LivingEntity) || !warning.uuid.equals(entity.getUUID()) || !entity.isAlive());
        });
        OriginAfterimage.tickPerfect(level);
    }

    @SubscribeEvent
    public static void entityLeft(EntityLeaveLevelEvent event) {
        if (event.getLevel() != level) return;
        var entity = event.getEntity();
        var warning = warnings.get(entity.getId());
        if (warning != null && warning.uuid.equals(entity.getUUID())) warnings.remove(entity.getId());
        var dodge = dodgeWindows.get(entity.getId());
        if (dodge != null && dodge.uuid.equals(entity.getUUID())) {
            dodgeWindows.remove(entity.getId());
            OriginAfterimage.removePerfect(dodge.uuid);
        }
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() == level) clear();
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    @SubscribeEvent
    public static void clone(ClientPlayerNetworkEvent.Clone event) {
        clear();
    }

    private static void clear() {
        warnings.clear();
        dodgeWindows.clear();
        OriginAfterimage.clearPerfect();
        level = null;
        cueTick = 0;
        collectingWarnings = false;
    }

    private WorldCombatCues() {}
}
