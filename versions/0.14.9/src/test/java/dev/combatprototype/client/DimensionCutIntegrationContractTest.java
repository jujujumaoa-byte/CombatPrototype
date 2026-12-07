package dev.combatprototype.client;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Static wiring checks complement the pure lifecycle tests without launching Minecraft. */
class DimensionCutIntegrationContractTest {
    private static String javaSource(String relative) throws IOException {
        return Files.readString(Path.of("src/main/java/dev/combatprototype", relative));
    }

    @Test void newChannelIsOptionalAndVersionedSeparatelyFromExistingCore() throws IOException {
        String networking = javaSource("network/CombatNetworking.java");
        assertTrue(networking.contains("CORE_PROTOCOL = \"15\""));
        assertTrue(networking.contains("DIMENSION_CUT_PROTOCOL = \"14\""));
        assertTrue(networking.contains("event.registrar(CORE_PROTOCOL)"));
        assertTrue(networking.contains("event.registrar(DIMENSION_CUT_PROTOCOL).optional()"));
        assertTrue(networking.contains("dimensionCut.playToServer(DimensionCutInputPayload.TYPE"));
        assertTrue(networking.contains("dimensionCut.playToClient(DimensionCutStatePayload.TYPE"));
        assertTrue(javaSource("client/CombatClient.java").contains("clientDimensionCutReceiver = ClientDimensionCutState::receive"));
    }

    @Test void wireMilestonesStayAlignedWithThePurePlaybackPolicy() throws IOException {
        String payload = javaSource("network/DimensionCutStatePayload.java");
        for (String field : new String[] {"CHARGE_START = 0", "CHARGE_PROGRESS = 1", "CHARGE_FULL = 2", "CHARGE_CANCEL = 3",
                "CUT_START = 4", "CUT_RESOLVE = 5", "CUT_END = 6", "CAMERA_STOP = 7", "NONE = 0", "NORMAL = 1", "PERFECT = 2"}) {
            assertTrue(payload.contains(field), field);
            assertTrue(javaSource("client/DimensionCutPlayback.java").contains(field), field);
        }
        assertTrue(payload.contains("buffer.writeUtf(value.orbitSpecId, 64)"));
        assertTrue(payload.contains("buffer.writeUtf(value.reason, 64)"));
        assertTrue(javaSource("network/DimensionCutInputPayload.java").contains("START = 0, RELEASE = 1, CANCEL = 2, KEEP_ALIVE = 3"));
    }

    @Test void actualSneakBindingSupportsKeyAndMouseEdgesAndTenTickHeartbeats() throws IOException {
        String input = javaSource("client/ClientDimensionCutInputHandler.java");
        assertTrue(input.contains("mc.options.keyShift.isDown()"));
        assertTrue(input.contains("key(InputEvent.Key event)"));
        assertTrue(input.contains("mouse(InputEvent.MouseButton.Post event)"));
        assertTrue(input.contains("++heldTicks % 10 == 0"));
        assertTrue(input.contains("ServerboundPlayerCommandPacket.Action.PRESS_SHIFT_KEY"));
        assertFalse(input.contains("ChargeManager"));
        assertFalse(input.contains("keyShift.setDown"));
        assertFalse(javaSource("state/ChargeKind.java").contains("DIMENSION"));
    }

    @Test void cameraHookIsClientOnlyAndWritesTheRenderCameraAfterVanillaSetup() throws IOException {
        String configuration = Files.readString(Path.of("src/main/resources/combatprototype.mixins.json"));
        String clientSection = configuration.substring(configuration.indexOf("\"client\""));
        assertTrue(clientSection.contains("\"DimensionCutCameraMixin\""));
        String mixin = javaSource("mixin/DimensionCutCameraMixin.java");
        assertTrue(mixin.contains("@Mixin(Camera.class)"));
        assertTrue(mixin.contains("@At(\"TAIL\")"));
        assertTrue(mixin.contains("setRotation(pose.yaw(), pose.pitch(), 0)"));
        assertFalse(mixin.contains("entity.setYRot"));
        assertFalse(mixin.contains("entity.setXRot"));
        String manager = javaSource("dimensioncut/DimensionCutManager.java");
        assertTrue(manager.contains("cut.viewers = cut.timeline.audience()"));
        assertTrue(manager.contains("new HashSet<>(cut.viewers)"));
        assertTrue(manager.contains("hasChannel(DimensionCutStatePayload.TYPE)"));
        assertTrue(manager.contains("cut.stats.sword(perfect?8:4)") && manager.contains("cut.stats.direct(perfect?1.5:1)"));
        assertTrue(manager.contains("if (cut == null && !start(player, input.token()))"));
        String state = javaSource("client/ClientDimensionCutState.java");
        assertTrue(state.contains("mc.level.getEntity(payload.ownerId())"));
        assertTrue(state.contains("owner.getUUID().equals(payload.ownerUuid())"));
        assertTrue(state.contains("!mc.player.isAlive()"));
        assertTrue(state.contains("mc.player.isSpectator()"));
        assertTrue(state.contains("unload(LevelEvent.Unload event)"));
        assertTrue(state.contains("if (connectionOwner != mc.getConnection()) PLAYBACK.disconnect()"));
    }
}
