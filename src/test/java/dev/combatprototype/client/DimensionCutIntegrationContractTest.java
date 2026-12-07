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

    @Test void presentationChannelRemainsOptionalAndDerivedUsesTheUnifiedInput() throws IOException {
        String networking = javaSource("network/CombatNetworking.java");
        assertTrue(networking.contains("CORE_PROTOCOL = \"16\""));
        assertTrue(networking.contains("DIMENSION_CUT_PROTOCOL = \"14\""));
        assertTrue(networking.contains("event.registrar(CORE_PROTOCOL)"));
        assertTrue(networking.contains("event.registrar(DIMENSION_CUT_PROTOCOL).optional()"));
        assertTrue(networking.contains("dimensionCut.playToClient(DimensionCutStatePayload.TYPE"));
        assertTrue(networking.contains("playToServer(DerivedSkillInputPayload.TYPE"));
        assertTrue(javaSource("client/CombatClient.java").contains("clientDimensionCutReceiver = ClientDimensionCutState::receive"));
    }

    @Test void retiredWireInputsKeepTheirRegistrationsWithoutDispatching() throws IOException {
        String networking = javaSource("network/CombatNetworking.java").replaceAll("\\s+", " ");
        for (String payload : new String[] {"DimensionCutInputPayload", "BodyslamInputPayload", "FinisherInputPayload"}) {
            assertTrue(networking.contains("playToServer(" + payload + ".TYPE, " + payload + ".CODEC, (data, context) -> {});"),
                    payload);
        }
    }

    @Test void aimedLegacyInputsAreDroppedBeforeUpdatingTheAimClock() throws IOException {
        String aimed = javaSource("aim/AimedActions.java").replaceAll("\\s+", " ");
        int drop = aimed.indexOf("if (input instanceof DimensionCutInputPayload || input instanceof BodyslamInputPayload"
                + " || input instanceof FinisherInputPayload) return;");
        int clock = aimed.indexOf("CLOCKS.computeIfAbsent(player");
        assertTrue(drop >= 0 && drop < clock);
        for (String manager : new String[] {"DimensionCutManager", "BodyslamManager", "FinisherManager"}) {
            assertFalse(aimed.contains(manager + ".handle("), manager);
        }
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
    }

    @Test void actualSneakBindingDispatchesOneFiveTickConfirmationOnTheSamePhysicalToken() throws IOException {
        String router = javaSource("client/CombatInputHandler.java");
        assertTrue(router.contains("edge(event.getAction(), event.getKey(), event.getScanCode(), false)"));
        assertTrue(router.contains("edge(event.getAction(), event.getButton(), 0, true)"));
        assertTrue(router.contains("matches(mc.options.keyShift, key, scan, mouse)"));
        assertTrue(router.contains("ClientDerivedInput.sneakPress(mc, useConflict(mc) || attackConflict(mc))"));
        assertTrue(router.contains("if (sneak) ClientDerivedInput.sneakRelease()"));
        assertTrue(router.contains("ClientDerivedInput.tickHolds(mc)"));

        String input = javaSource("client/ClientDerivedInput.java");
        assertEquals(250_000_000L, dev.combatprototype.input.DerivedGesture.ULTIMATE_HOLD_NANOS);
        assertTrue(input.contains("route(DerivedSkillInputPayload.ULTIMATE_SNEAK"));
        assertTrue(input.contains("ClientPhysicalPress.capture(mc, mc.options.keyShift, CombatInputHandler.nextPhysicalInput())"));
        assertTrue(input.contains("send(gesture, DerivedSkillInputPayload.PRESS"));
        assertTrue(input.contains("!sneak.released && !sneak.completed"));
        assertTrue(input.contains("System.nanoTime() - sneak.press.startedNanos() >= DerivedGesture.ULTIMATE_HOLD_NANOS"));
        assertTrue(input.contains("sneak.completed = true;"));
        assertTrue(input.contains("send(sneak, DerivedSkillInputPayload.COMPLETE"));
        assertTrue(input.contains("send(gesture, DerivedSkillInputPayload.RELEASE"));
        assertTrue(input.contains("send(gesture, DerivedSkillInputPayload.CANCEL"));
        assertTrue(input.contains("new DerivedSkillInputPayload(press.id(), route.binding(), action)"));
        assertTrue(input.contains("static void sneakRelease() {\n        sneak = release(sneak);".replace("\n", System.lineSeparator()))
                || input.contains("static void sneakRelease() {\n        sneak = release(sneak);"));
        assertFalse(input.contains("ChargeManager"));
        assertFalse(input.contains("keyShift.setDown"));
        assertFalse(javaSource("state/ChargeKind.java").contains("DIMENSION"));
    }

    @Test void legacyDerivedAndUltimateHandlersCannotSendInputPackets() throws IOException {
        for (String handler : new String[] {"ClientDerivedSkills", "ClientDimensionCutInputHandler", "ClientFinisherInputHandler"}) {
            String legacy = javaSource("client/" + handler + ".java");
            assertFalse(legacy.contains("InputEvent."));
            assertFalse(legacy.contains("InputPayload"));
            assertFalse(legacy.contains(".consumeClick("));
            assertFalse(legacy.contains("sendToServer"));
        }
        assertFalse(javaSource("client/ClientDerivedSkills.java").contains("pollBack("));
    }

    @Test void focusLossAndBindingConflictsDoNotArmSecondaryGestures() throws IOException {
        String router = javaSource("client/CombatInputHandler.java");
        assertTrue(router.contains("if (modifier && !sharedModifierBinding(mc, key, scan, mouse))"));
        assertTrue(router.contains("!use && !attack && !modifier && back != sneak && !otherMovementBinding"));
        assertTrue(router.contains("activeMatch(mc.options.keyUp, key, scan, mouse)"));
        assertTrue(router.indexOf("action == GLFW.GLFW_REPEAT") < router.indexOf("ClientDerivedInput.modifierPress(mc"));

        String input = javaSource("client/ClientDerivedInput.java");
        assertTrue(input.contains("previous.released && previous.awaitsPair()"));
        assertTrue(input.contains("!physicallyDown(mc, modifier.press.binding())"));
        assertTrue(input.contains("GLFW.glfwGetMouseButton(window, key.getValue())"));
        assertFalse(input.contains("keyDown.setDown"));
        String focus = javaSource("mixin/ClientDerivedFocusMixin.java");
        assertTrue(focus.contains("method = \"setWindowActive\""));
        assertTrue(focus.contains("if (!active) ClientDerivedSkills.cancelPendingInputs()"));
    }

    @Test void unmodifiedPhaseAttacksUseDerivedInputWhileTimeStopStillUsesCharge() throws IOException {
        String input = javaSource("client/ClientDerivedInput.java");
        int followUp = input.indexOf("if (grab != null) return new Route(DerivedSkillInputPayload.ATTACK, Source.SUSANOO");
        int direct = input.indexOf("if (modified) return route(DerivedSkillInputPayload.DIRECT_ATTACK");
        assertTrue(followUp >= 0 && direct > followUp);
        assertTrue(input.contains("if (source == Source.PHASE) return route(DerivedSkillInputPayload.ATTACK, source, false)"));
        assertTrue(input.contains("!CombatStatus.isOrdinaryPhased(mc.player)"));
        assertFalse(input.contains("PhaseDashInputPayload"));
        assertFalse(input.contains("source == Source.TIME_STOP && hand == Hand.EMPTY"));
        String router = javaSource("client/CombatInputHandler.java");
        assertFalse(router.contains("PhaseDashInputPayload"));
        assertTrue(router.contains("ClientDerivedInput.attackRelease(attackPress.id())"));
        assertTrue(router.contains("start(chargeSelected)"));
    }

    @Test void capsAttackOwnershipUsesTheChargeClassifierWhileAllowingVanillaItems() throws IOException {
        String input = javaSource("client/ClientDerivedInput.java");
        assertTrue(input.contains("return press.modifier() && WeaponClassifier.classifyCharge(mc.player) != ChargeKind.NONE"));
        String router = javaSource("client/CombatInputHandler.java");
        assertTrue(router.contains("selected == ChargeKind.NONE && !attackPress.modifier() && ordinaryTimeStopPress(mc)"));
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
        assertTrue(manager.contains("? participants(cut) : cut.timeline.audience()"));
        assertTrue(manager.contains("DimensionCutStatePayload.CAMERA_STOP, \"range_exit\", released"));
        assertTrue(manager.contains("new HashSet<>(cut.viewers)"));
        assertTrue(manager.contains("hasChannel(DimensionCutStatePayload.TYPE)"));
        assertTrue(manager.contains("cut.stats.sword(8) : cut.stats.sword(4) + cut.stats.direct(1)"));
        assertTrue(manager.contains("direct.finish(cut.stats.direct(1.5))"));
        String state = javaSource("client/ClientDimensionCutState.java");
        assertTrue(state.contains("mc.level.getEntity(payload.ownerId())"));
        assertTrue(state.contains("owner.getUUID().equals(payload.ownerUuid())"));
        assertTrue(state.contains("!mc.player.isAlive()"));
        assertTrue(state.contains("mc.player.isSpectator()"));
        assertTrue(state.contains("unload(LevelEvent.Unload event)"));
        assertTrue(state.contains("if (connectionOwner != mc.getConnection()) PLAYBACK.disconnect()"));
    }
}
