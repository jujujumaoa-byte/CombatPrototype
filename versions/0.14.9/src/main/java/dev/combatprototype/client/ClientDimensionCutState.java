package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.network.DimensionCutStatePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;

/** One instance-bound presentation per connection, with independent local cleanup. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientDimensionCutState {
    private static final DimensionCutPlayback PLAYBACK = new DimensionCutPlayback();
    private static DimensionCutStatePayload state;
    private static Object levelOwner, playerOwner, connectionOwner;
    private static long ticks;

    private static void context() {
        Minecraft mc = Minecraft.getInstance();
        if (levelOwner != mc.level || playerOwner != mc.player || connectionOwner != mc.getConnection()) {
            if (connectionOwner != mc.getConnection()) PLAYBACK.disconnect();
            close();
            levelOwner = mc.level;
            playerOwner = mc.player;
            connectionOwner = mc.getConnection();
        }
    }

    private static boolean validOwner(DimensionCutStatePayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.getConnection() == null || !mc.player.isAlive()
                || mc.player.isSpectator() || mc.screen != null || !mc.isWindowActive()
                || !payload.dimension().equals(mc.level.dimension().location())) return false;
        Entity owner = mc.level.getEntity(payload.ownerId());
        return owner != null && owner.getUUID().equals(payload.ownerUuid()) && owner.isAlive()
                && !owner.isRemoved() && !owner.isSpectator();
    }

    public static void receive(DimensionCutStatePayload payload) {
        context();
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !payload.dimension().equals(mc.level.dimension().location())
                || !payload.finite()) return;
        if (payload.instanceId().equals(DimensionCutStatePayload.NO_INSTANCE)) {
            if (payload.stage() == DimensionCutStatePayload.CHARGE_CANCEL && payload.ownerUuid().equals(mc.player.getUUID())
                    && payload.reason().equals("rejected")) ClientDimensionCutInputHandler.receive(payload);
            return;
        }
        var frame = new DimensionCutPlayback.Frame(payload.instanceId(), payload.ownerId(), payload.ownerUuid(),
                payload.dimension().toString(), payload.timeStopSource(), payload.token(), payload.sequence(), payload.stage(),
                payload.branch(), payload.sessionStartTick(), payload.startTick(), payload.elapsedTicks(), payload.durationTicks(), payload.cameraAudience());
        if (!frame.terminal() && !validOwner(payload)) {
            if (state != null && state.instanceId().equals(payload.instanceId())) close();
            return;
        }
        boolean own = payload.ownerUuid().equals(mc.player.getUUID()) && payload.ownerId() == mc.player.getId();
        long serverTick = ClientParryClock.epoch() == 0 ? -1 : ClientParryClock.inputTick();
        if (!PLAYBACK.accept(frame, ticks, serverTick, own)) return;
        if (PLAYBACK.active() == null) state = null;
        else if (PLAYBACK.active().instanceId().equals(payload.instanceId())) state = payload;
        reconcileCamera();
        if (own) ClientDimensionCutInputHandler.receive(payload);
        NeoForge.EVENT_BUS.post(new ClientDimensionCutTimelineEvent(payload));
    }

    public static DimensionCutStatePayload snapshot() { return state; }

    public static double elapsed(float partialTick) { return PLAYBACK.elapsed(ticks, partialTick); }

    static void closeOwnToken(long token) {
        Minecraft mc = Minecraft.getInstance();
        if (state != null && state.token() == token && mc.player != null && state.ownerUuid().equals(mc.player.getUUID())) close();
    }

    private static void reconcileCamera() {
        if (state != null && PLAYBACK.active() != null && PLAYBACK.active().camera()) DimensionCutCameraController.bind(state);
        else DimensionCutCameraController.release();
    }

    private static void close() {
        PLAYBACK.close();
        state = null;
        DimensionCutCameraController.release();
    }

    /** Camera.setup calls this after vanilla setup, so orbit rotation never reaches an entity. */
    public static DimensionCutOrbit.Pose cameraPose(float partialTick) {
        if (state == null || PLAYBACK.active() == null || !PLAYBACK.active().camera()) return null;
        if (!validOwner(state)) { close(); return null; }
        return DimensionCutCameraController.sample(PLAYBACK.elapsed(ticks, partialTick));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST) public static void tick(ClientTickEvent.Pre event) {
        ticks++;
        context();
        if (state == null) return;
        long token = state.token();
        boolean own = Minecraft.getInstance().player != null && state.ownerUuid().equals(Minecraft.getInstance().player.getUUID());
        if (PLAYBACK.tick(ticks, validOwner(state))) {
            state = null;
            DimensionCutCameraController.release();
            if (own) ClientDimensionCutInputHandler.cancelToken(token);
        } else reconcileCamera();
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) { if (event.getLevel() == levelOwner) close(); }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone event) { close(); }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        close();
        PLAYBACK.disconnect();
        levelOwner = null;
        playerOwner = null;
        connectionOwner = null;
        ticks = 0;
    }

    @SubscribeEvent public static void hud(RenderGuiEvent.Post event) {
        context();
        Minecraft mc = Minecraft.getInstance();
        if (state == null || PLAYBACK.active() == null) return;
        if (!validOwner(state)) { close(); return; }
        long serverTick = ClientParryClock.epoch() == 0 ? -1 : ClientParryClock.inputTick();
        var view = DimensionCutHud.sample(PLAYBACK.active(), serverTick, true, mc.options.hideGui);
        DimensionCutHudRenderer.render(event.getGuiGraphics(), view);
    }
    private ClientDimensionCutState() {}
}
