package dev.combatprototype.client;

import static dev.combatprototype.client.DimensionCutPlayback.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DimensionCutPlaybackTest {
    private final UUID instance = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();
    private final UUID source = UUID.randomUUID();
    private final DimensionCutPlayback playback = new DimensionCutPlayback();

    private Frame frame(UUID id, UUID actor, long token, int sequence, byte stage, byte branch,
                        long sessionStart, long phaseStart, int elapsed, int duration, boolean audience) {
        return new Frame(id, 17, actor, "minecraft:overworld", source, token, sequence, stage, branch,
                sessionStart, phaseStart, elapsed, duration, audience);
    }

    private Frame perfect(int sequence, byte stage, int elapsed) {
        return frame(instance, owner, 1, sequence, stage, PERFECT, 0, 120, elapsed, 50, true);
    }

    private Frame charge(int sequence, byte stage, int elapsed) {
        return frame(instance, owner, 1, sequence, stage, NONE, 0, 0, elapsed, 40, false);
    }

    @Test void chargeProgressAndFullUseOnlyAcknowledgedElapsed() {
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, 0, true));
        assertTrue(playback.accept(charge(2, CHARGE_PROGRESS, 36), 10, 36, true));
        assertEquals(36, playback.elapsed(20, 0.5f));
        assertTrue(playback.accept(charge(3, CHARGE_FULL, 40), 20, 40, true));
        assertTrue(playback.accept(charge(4, CHARGE_PROGRESS, 48), 28, 48, true));
        assertEquals(48, playback.elapsed(29, 0));
        assertFalse(playback.accept(charge(5, CHARGE_PROGRESS, 36), 29, 48, true));
    }

    @Test void chargeMayTransitionToPerfectOnce() {
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, 0, true));
        assertTrue(playback.accept(charge(2, CHARGE_FULL, 40), 40, 40, true));
        assertTrue(playback.accept(frame(instance, owner, 1, 3, CUT_START, PERFECT, 0, 40, 0, 100, true), 40, 40, true));
        assertTrue(playback.active().camera());
        assertFalse(playback.accept(charge(4, CHARGE_PROGRESS, 44), 44, 44, true));
    }

    @Test void duplicateAndOutOfOrderSequencesAreIgnored() {
        assertTrue(playback.accept(perfect(3, CUT_START, 0), 0, 120, false));
        assertFalse(playback.accept(perfect(3, CUT_START, 0), 1, 121, false));
        assertFalse(playback.accept(perfect(2, CUT_END, 50), 1, 121, false));
        assertEquals(3, playback.active().sequence());
    }

    @Test void lateChargeAfterPerformanceCannotReopenHud() {
        assertTrue(playback.accept(perfect(3, CUT_START, 0), 0, 120, true));
        assertFalse(playback.accept(charge(4, CHARGE_FULL, 120), 1, 121, true));
        assertTrue(playback.active().camera());
    }

    @ParameterizedTest @ValueSource(bytes = {CUT_END, CAMERA_STOP})
    void terminalReleasesAndBlocksNewerSequenceStarts(byte terminal) {
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 0, 120, false));
        assertTrue(playback.accept(perfect(2, terminal, 50), 50, 170, false));
        assertNull(playback.active());
        assertFalse(playback.accept(perfect(3, CUT_START, 0), 51, -1, false));
        assertNull(playback.active());
    }

    @Test void terminalArrivingBeforeStartLeavesATombstone() {
        assertTrue(playback.accept(perfect(5, CAMERA_STOP, 50), 0, 170, false));
        assertFalse(playback.accept(perfect(4, CUT_START, 0), 1, -1, false));
        assertFalse(playback.accept(perfect(6, CUT_START, 0), 1, -1, false));
    }

    @Test void chargeCancelCannotRestartFromLateProgress() {
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, 0, true));
        assertTrue(playback.accept(charge(2, CHARGE_CANCEL, 20), 20, 20, true));
        assertFalse(playback.accept(charge(3, CHARGE_PROGRESS, 24), 24, 24, true));
    }

    @Test void staleStartAtOrBeyondTheServerEndpointIsDiscarded() {
        assertFalse(playback.accept(perfect(1, CUT_START, 0), 0, 170, false));
        assertFalse(playback.accept(perfect(2, CUT_START, 0), 1, 171, false));
        assertNull(playback.active());
    }

    @Test void delayedStartJoinsItsActualElapsedPoint() {
        assertTrue(playback.accept(perfect(1, CUT_START, 8), 100, 140, false));
        assertEquals(20, playback.elapsed(100, 0));
        assertFalse(playback.tick(139, true));
        assertTrue(playback.tick(140, true));
    }

    @Test void hardDeadlineIsNotRenewedByDuplicateStartOrResolve() {
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 100, 120, false));
        assertTrue(playback.accept(perfect(2, CUT_START, 0), 120, 140, false));
        assertTrue(playback.accept(perfect(3, CUT_RESOLVE, 50), 150, 170, false));
        assertFalse(playback.accept(perfect(4, CUT_START, 0), 151, 170, false));
        assertFalse(playback.tick(159, true));
        assertTrue(playback.tick(160, true));
        assertFalse(playback.accept(perfect(5, CUT_START, 0), 161, -1, false));
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void perfect100SettlesAndReleasesCasterAndObserverOnTheSamePacket(boolean localOwner) {
        Frame start = frame(instance, owner, 1, 1, CUT_START, PERFECT, 0, 120, 0, 100, true);
        Frame early = frame(instance, owner, 1, 2, CUT_RESOLVE, PERFECT, 0, 120, 99, 100, true);
        Frame settle = frame(instance, owner, 1, 3, CUT_RESOLVE, PERFECT, 0, 120, 100, 100, true);
        assertTrue(playback.accept(start, 0, 120, localOwner));
        assertFalse(playback.accept(early, 99, 219, localOwner));
        assertTrue(playback.active().camera());
        assertTrue(playback.accept(settle, 100, 220, localOwner));
        assertNull(playback.active());
        assertFalse(playback.accept(settle, 101, 221, localOwner));
    }

    @ParameterizedTest @ValueSource(ints = {1, 16, 50, 100})
    void configuredPerformanceAlwaysTimesOutAtDurationPlusTen(int duration) {
        Frame start = frame(instance, owner, 1, 1, CUT_START, PERFECT, 0, 120, 0, duration, true);
        assertTrue(playback.accept(start, 200, -1, false));
        assertFalse(playback.tick(200 + duration + 9, true));
        assertTrue(playback.tick(200 + duration + 10, true));
        assertNull(playback.active());
    }

    @Test void heartbeatTimeoutCleansHudAndCannotBeRevived() {
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, 0, true));
        assertTrue(playback.accept(charge(2, CHARGE_PROGRESS, 24), 24, 24, true));
        assertFalse(playback.tick(53, true));
        assertTrue(playback.tick(54, true));
        assertFalse(playback.accept(charge(3, CHARGE_PROGRESS, 56), 56, 56, true));
    }

    @ParameterizedTest @ValueSource(strings = {"death", "disconnect", "spectator", "dimension_change", "world_unload",
            "actor_missing", "actor_uuid_mismatch", "player_replaced", "focus_lost"})
    void invalidLifecycleImmediatelyClosesTheBoundInstance(String reason) {
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 0, 120, false), reason);
        assertTrue(playback.tick(1, false), reason);
        assertNull(playback.active(), reason);
        assertFalse(playback.accept(perfect(2, CUT_START, 0), 2, -1, false), reason);
    }

    @Test void localClockReversalCleansInsteadOfExtending() {
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 100, -1, false));
        assertTrue(playback.tick(99, true));
        assertNull(playback.active());
    }

    @Test void oldEndAndStopCannotReleaseANewerInstance() {
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 0, 120, true));
        assertTrue(playback.accept(perfect(2, CUT_END, 50), 50, 170, true));
        UUID next = UUID.randomUUID();
        Frame newer = frame(next, owner, 2, 1, CUT_START, PERFECT, 200, 320, 0, 50, true);
        assertTrue(playback.accept(newer, 200, 320, true));
        assertFalse(playback.accept(perfect(3, CAMERA_STOP, 50), 201, 321, true));
        assertEquals(next, playback.active().instanceId());
    }

    @Test void terminalForAnotherActorDoesNotAffectCurrentCamera() {
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 0, 120, false));
        Frame other = frame(UUID.randomUUID(), UUID.randomUUID(), 1, 8, CUT_END, PERFECT, 0, 120, 50, 50, true);
        assertTrue(playback.accept(other, 1, 121, false));
        assertEquals(instance, playback.active().instanceId());
    }

    @Test void sourceDimensionAndEntityIdAreBoundForTheWholeInstance() {
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 0, 120, false));
        Frame wrongSource = new Frame(instance, 17, owner, "minecraft:overworld", UUID.randomUUID(), 1, 2,
                CUT_END, PERFECT, 0, 120, 50, 50, true);
        Frame wrongDimension = new Frame(instance, 17, owner, "minecraft:the_nether", source, 1, 2,
                CUT_END, PERFECT, 0, 120, 50, 50, true);
        Frame wrongId = new Frame(instance, 18, owner, "minecraft:overworld", source, 1, 2,
                CUT_END, PERFECT, 0, 120, 50, 50, true);
        assertFalse(playback.accept(wrongSource, 1, 121, false));
        assertFalse(playback.accept(wrongDimension, 1, 121, false));
        assertFalse(playback.accept(wrongId, 1, 121, false));
        assertNotNull(playback.active());
    }

    @Test void aDifferentOwnerCannotReuseTheActiveInstanceForStartOrStop() {
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 0, 120, false));
        UUID otherOwner = UUID.randomUUID();
        Frame wrongStart = frame(instance, otherOwner, 1, 2, CUT_START, PERFECT, 0, 120, 0, 50, true);
        Frame wrongStop = frame(instance, otherOwner, 1, 3, CAMERA_STOP, PERFECT, 0, 120, 50, 50, true);
        assertFalse(playback.accept(wrongStart, 1, 121, false));
        assertFalse(playback.accept(wrongStop, 1, 121, false));
        assertEquals(owner, playback.active().ownerUuid());
    }

    @Test void normalBranchNeverOwnsCamera() {
        Frame normal = frame(instance, owner, 1, 1, CUT_START, NORMAL, 0, 123, 0, 16, false);
        assertTrue(playback.accept(normal, 0, 123, true));
        assertFalse(playback.active().camera());
        assertFalse(playback.active().charging());
    }

    @Test void onlyPerfectAudienceCanStartARemoteCamera() {
        Frame outside = frame(instance, owner, 1, 1, CUT_START, PERFECT, 0, 120, 0, 50, false);
        assertFalse(playback.accept(outside, 0, 120, false));
        assertNull(playback.active());
        assertFalse(playback.accept(charge(1, CHARGE_START, 0), 0, 0, false));
    }

    @Test void progressAndResolveCannotEnrollALateAudienceMember() {
        assertFalse(playback.accept(charge(2, CHARGE_PROGRESS, 4), 0, 4, true));
        assertFalse(playback.accept(perfect(5, CUT_RESOLVE, 50), 0, 170, false));
        assertNull(playback.active());
    }

    @Test void aLocalPerfectScenePreemptsRemoteButOldRemoteStopCannotReleaseIt() {
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 0, 120, false));
        UUID own = UUID.randomUUID(), ownInstance = UUID.randomUUID();
        Frame local = frame(ownInstance, own, 1, 1, CUT_START, PERFECT, 1, 121, 0, 50, true);
        assertTrue(playback.accept(local, 1, 121, true));
        assertTrue(playback.accept(perfect(2, CAMERA_STOP, 50), 2, 122, false));
        assertEquals(ownInstance, playback.active().instanceId());
    }

    @Test void ignoredRemoteSceneCannotReappearAfterCurrentEnds() {
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 0, 120, false));
        UUID other = UUID.randomUUID(), otherInstance = UUID.randomUUID();
        Frame ignored = frame(otherInstance, other, 1, 1, CUT_START, PERFECT, 1, 121, 0, 50, true);
        assertFalse(playback.accept(ignored, 1, 121, false));
        assertTrue(playback.accept(perfect(2, CUT_END, 50), 50, 170, false));
        Frame late = frame(otherInstance, other, 1, 2, CUT_START, PERFECT, 1, 121, 2, 50, true);
        assertFalse(playback.accept(late, 51, -1, false));
    }

    @Test void closingAnOlderActiveSceneCannotRegressANewerTerminalWatermark() {
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 0, 120, false));
        UUID nextInstance = UUID.randomUUID();
        Frame newerEnd = frame(nextInstance, owner, 2, 2, CUT_END, PERFECT, 1, 121, 50, 50, true);
        assertTrue(playback.accept(newerEnd, 1, 171, false));
        playback.close();
        Frame lateStart = frame(nextInstance, owner, 2, 3, CUT_START, PERFECT, 1, 121, 0, 50, true);
        assertFalse(playback.accept(lateStart, 2, -1, false));
        assertNull(playback.active());
    }

    @Test void reconnectingActorMayResetTokensWithANewerServerSessionTick() {
        assertTrue(playback.accept(perfect(1, CUT_END, 50), 0, 170, false));
        Frame reconnected = frame(UUID.randomUUID(), owner, 1, 1, CUT_START, PERFECT, 200, 320, 0, 50, true);
        assertTrue(playback.accept(reconnected, 1, 320, false));
    }

    @Test void sameTickReplacementNeedsANewerTokenAndDifferentInstance() {
        assertTrue(playback.accept(perfect(1, CUT_END, 50), 0, 170, false));
        Frame collision = frame(UUID.randomUUID(), owner, 1, 1, CUT_START, PERFECT, 0, 120, 0, 50, true);
        assertFalse(playback.accept(collision, 1, -1, true));
        Frame next = frame(UUID.randomUUID(), owner, 2, 1, CUT_START, PERFECT, 0, 120, 0, 50, true);
        assertTrue(playback.accept(next, 1, -1, true));
    }

    @Test void closeRetainsHistoryWhileDisconnectResetsConnectionHistory() {
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 0, 120, false));
        playback.close();
        assertFalse(playback.accept(perfect(2, CUT_START, 0), 1, -1, false));
        playback.disconnect();
        assertTrue(playback.accept(perfect(1, CUT_START, 0), 0, -1, false));
    }

    @Test void malformedBranchDurationStageAndSequenceAreRejected() {
        assertFalse(valid(frame(instance, owner, 0, 1, CUT_START, PERFECT, 0, 120, 0, 50, true)));
        assertFalse(valid(frame(instance, owner, 1, 0, CUT_START, PERFECT, 0, 120, 0, 50, true)));
        assertFalse(valid(frame(instance, owner, 1, 1, (byte) 8, PERFECT, 0, 120, 0, 50, true)));
        assertFalse(valid(frame(instance, owner, 1, 1, CUT_START, NORMAL, 0, 120, 0, 16, true)));
        assertFalse(valid(frame(instance, owner, 1, 1, CUT_START, PERFECT, 0, 120, 51, 50, true)));
        assertFalse(valid(frame(instance, owner, 1, 1, CUT_START, PERFECT, 0, 120, 0, 101, true)));
        assertFalse(valid(frame(instance, owner, 1, 1, CHARGE_START, PERFECT, 0, 0, 0, 120, false)));
    }
}
