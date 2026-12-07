package dev.combatprototype.client;

import static dev.combatprototype.client.DimensionCutHud.Appearance.*;
import static dev.combatprototype.client.DimensionCutPlayback.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class DimensionCutHudTest {
    private final UUID instance = UUID.randomUUID(), owner = UUID.randomUUID(), source = UUID.randomUUID();
    private static final long START = 1_000;
    private final DimensionCutPlayback playback = new DimensionCutPlayback();

    private Frame charge(int sequence, byte stage, int elapsed) {
        return new Frame(instance, 7, owner, "minecraft:overworld", source, 1, sequence, stage, NONE,
                START, START, elapsed, 120, false);
    }

    private DimensionCutHud.View view(Frame frame, long serverTick) {
        return DimensionCutHud.sample(frame, serverTick, true, false);
    }

    @Test void chargeMilestonesSelectTheActualFourPngPaths() {
        assertEquals("textures/gui/dimension_cut/empty.png", view(charge(1, CHARGE_START, 0), START).appearance().texturePath());
        assertEquals("textures/gui/dimension_cut/progress.png", view(charge(2, CHARGE_PROGRESS, 72), START + 72).appearance().texturePath());
        assertEquals("textures/gui/dimension_cut/perfect-window.png", view(charge(3, CHARGE_FULL, 120), START + 120).appearance().texturePath());
        assertEquals("textures/gui/dimension_cut/full.png", view(charge(4, CHARGE_PROGRESS, 124), START + 124).appearance().texturePath());
    }

    @Test void progressUsesReceivedServerTimeBetweenFourTickMilestones() {
        Frame progress = charge(2, CHARGE_PROGRESS, 24);
        assertEquals(24.0 / 120, view(progress, START + 24).progress(), 1e-12);
        assertEquals(27.0 / 120, view(progress, START + 27).progress(), 1e-12);
        assertEquals(24.0 / 120, view(progress, START + 20).progress(), 1e-12);
        assertEquals(24.0 / 120, view(progress, -1).progress(), 1e-12);
    }

    @Test void startStaysEmptyAndProgressDoesNotInventAFullMilestone() {
        assertEquals(EMPTY, view(charge(1, CHARGE_START, 0), START + 3).appearance());
        assertEquals(0, view(charge(1, CHARGE_START, 0), START + 3).progress());
        var atThreshold = view(charge(2, CHARGE_PROGRESS, 116), START + 120);
        assertEquals(PROGRESS, atThreshold.appearance());
        assertEquals(1, atThreshold.progress());
    }

    @Test void perfectWindowUsesTheExistingThreeServerTicksAndThenExpires() {
        Frame full = charge(3, CHARGE_FULL, 120);
        for (int elapsed = 120; elapsed < 123; elapsed++)
            assertEquals(PERFECT_WINDOW, view(full, START + elapsed).appearance());
        assertEquals(FULL, view(full, START + 123).appearance());
        assertEquals(FULL, view(full, START + 124).appearance());
        assertEquals(FULL, view(charge(4, CHARGE_FULL, 124), START + 122).appearance());
    }

    @Test void missingClockConservativelyShowsFullWithoutAnUnconfirmedPerfectWindow() {
        assertEquals(FULL, view(charge(3, CHARGE_FULL, 120), -1).appearance());
        assertEquals(FULL, view(charge(3, CHARGE_FULL, 120), START - 1).appearance());
        assertFalse(view(charge(3, CHARGE_FULL, 119), START + 120).visible());
    }

    @Test void aHeldFullChargeKeepsTheFullAppearanceOnLaterProgressPackets() {
        // The server sends CHARGE_PROGRESS again every four ticks after its single CHARGE_FULL.
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, START, true));
        assertTrue(playback.accept(charge(2, CHARGE_FULL, 120), 120, START + 120, true));
        assertTrue(playback.accept(charge(3, CHARGE_PROGRESS, 124), 124, START + 124, true));
        assertEquals(FULL, view(playback.active(), START + 124).appearance());
        assertEquals(1, view(playback.active(), START + 124).progress());
    }

    @Test void fillWidthsFollowLiveRatiosAcrossAndBeyondTheSixtyPercentSample() {
        assertEquals(0, view(charge(2, CHARGE_PROGRESS, 0), -1).fillWidth(395));
        assertEquals(98, view(charge(2, CHARGE_PROGRESS, 30), -1).fillWidth(395));
        assertEquals(237, view(charge(2, CHARGE_PROGRESS, 72), -1).fillWidth(395));
        assertEquals(355, view(charge(2, CHARGE_PROGRESS, 108), -1).fillWidth(395));
        assertEquals(395, view(charge(2, CHARGE_PROGRESS, 120), -1).fillWidth(395));
        assertEquals(395, view(charge(2, CHARGE_PROGRESS, Integer.MAX_VALUE), -1).fillWidth(395));
        assertEquals(0, view(charge(2, CHARGE_PROGRESS, 72), -1).fillWidth(-1));
        assertEquals(118, view(charge(2, CHARGE_PROGRESS, 72), -1).fillWidth(197));
    }

    @Test void scaledFillWidthsAreMonotonicAndStayInsideTheTrack() {
        for (int width : new int[] {1, 17, 120, 197, 395}) {
            int previous = 0;
            for (int elapsed = 0; elapsed <= 240; elapsed++) {
                int actual = view(charge(2, CHARGE_PROGRESS, elapsed), -1).fillWidth(width);
                assertTrue(actual >= previous && actual <= width, "elapsed=" + elapsed + ", width=" + width);
                previous = actual;
            }
            assertEquals(width, previous);
        }
    }

    @Test void hideGuiAndInvalidOwnerSuppressBothPngAndFallbackWithoutKeepingAHudState() {
        Frame frame = charge(2, CHARGE_PROGRESS, 72);
        assertFalse(DimensionCutHud.sample(frame, START + 72, true, true).visible());
        assertFalse(DimensionCutHud.sample(frame, START + 72, false, false).visible());
        assertFalse(view(null, START).visible());
        assertEquals(0, DimensionCutHud.sample(frame, START + 72, true, true).fillWidth(395));
        assertTrue(view(frame, START + 72).visible());
    }

    @Test void cancelClearsTheHudAndDelayedProgressCannotResurrectIt() {
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, START, true));
        assertTrue(playback.accept(charge(2, CHARGE_PROGRESS, 72), 72, START + 72, true));
        assertTrue(playback.accept(charge(3, CHARGE_CANCEL, 73), 73, START + 73, true));
        assertFalse(view(playback.active(), START + 73).visible());
        assertFalse(playback.accept(charge(4, CHARGE_PROGRESS, 76), 76, START + 76, true));
        assertFalse(view(playback.active(), START + 76).visible());
    }

    @Test void bothCutBranchesHideTheHudImmediately() {
        for (byte branch : new byte[] {NORMAL, PERFECT}) {
            playback.disconnect();
            assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, START, true));
            Frame cut = new Frame(instance, 7, owner, "minecraft:overworld", source, 1, 2, CUT_START, branch,
                    START, START + 120, 0, branch == PERFECT ? 50 : 16, branch == PERFECT);
            assertTrue(playback.accept(cut, 120, START + 120, true));
            assertFalse(view(playback.active(), START + 120).visible());
        }
    }

    @Test void lifecycleInvalidationAndExplicitCloseDropTheHudAndRetainTombstones() {
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, START, true));
        assertTrue(playback.tick(1, false)); // death / removed or invalid owner
        assertFalse(view(playback.active(), START + 1).visible());
        assertFalse(playback.accept(charge(2, CHARGE_PROGRESS, 4), 4, START + 4, true));
        playback.disconnect();
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, START, true));
        playback.close(); // level unload / player clone / local input cancellation
        playback.close();
        assertFalse(view(playback.active(), START + 1).visible());
        assertFalse(playback.accept(charge(2, CHARGE_PROGRESS, 4), 4, START + 4, true));
    }

    @Test void disconnectDropsTheHudAndNextConnectionNeedsANewStart() {
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, START, true));
        playback.disconnect();
        assertFalse(view(playback.active(), -1).visible());
        assertFalse(playback.accept(charge(2, CHARGE_PROGRESS, 4), 4, START + 4, true));
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, START, true));
        assertEquals(EMPTY, view(playback.active(), START).appearance());
    }

    @Test void theExistingChargeWatchdogAlsoClearsTheHud() {
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, START, true));
        assertFalse(playback.tick(29, true));
        assertTrue(playback.tick(30, true));
        assertFalse(view(playback.active(), START + 30).visible());
    }
}
