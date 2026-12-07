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
                START, START, elapsed, 40, false);
    }

    private DimensionCutHud.View view(Frame frame, long serverTick) {
        return DimensionCutHud.sample(frame, serverTick, true, false);
    }

    @Test void chargeMilestonesSelectTheActualFourPngPaths() {
        assertEquals("textures/gui/dimension_cut/empty.png", view(charge(1, CHARGE_START, 0), START).appearance().texturePath());
        assertEquals("textures/gui/dimension_cut/progress.png", view(charge(2, CHARGE_PROGRESS, 24), START + 24).appearance().texturePath());
        assertEquals("textures/gui/dimension_cut/perfect-window.png", view(charge(3, CHARGE_FULL, 40), START + 40).appearance().texturePath());
        assertEquals("textures/gui/dimension_cut/full.png", view(charge(4, CHARGE_PROGRESS, 44), START + 44).appearance().texturePath());
    }

    @Test void progressUsesReceivedServerTimeBetweenFourTickMilestones() {
        Frame progress = charge(2, CHARGE_PROGRESS, 24);
        assertEquals(24.0 / 40, view(progress, START + 24).progress(), 1e-12);
        assertEquals(27.0 / 40, view(progress, START + 27).progress(), 1e-12);
        assertEquals(24.0 / 40, view(progress, START + 20).progress(), 1e-12);
        assertEquals(24.0 / 40, view(progress, -1).progress(), 1e-12);
    }

    @Test void startStaysEmptyAndProgressDoesNotInventAFullMilestone() {
        assertEquals(EMPTY, view(charge(1, CHARGE_START, 0), START + 3).appearance());
        assertEquals(0, view(charge(1, CHARGE_START, 0), START + 3).progress());
        var atThreshold = view(charge(2, CHARGE_PROGRESS, 36), START + 40);
        assertEquals(PROGRESS, atThreshold.appearance());
        assertEquals(1, atThreshold.progress());
    }

    @Test void perfectWindowUsesExactlyTheFirstFullServerTick() {
        Frame full = charge(3, CHARGE_FULL, 40);
        assertEquals(PERFECT_WINDOW, view(full, START + 40).appearance());
        assertEquals(FULL, view(full, START + 41).appearance());
        assertEquals(FULL, view(full, START + 44).appearance());
        assertEquals(FULL, view(charge(4, CHARGE_FULL, 44), START + 40).appearance());
    }

    @Test void missingClockConservativelyShowsFullWithoutAnUnconfirmedPerfectWindow() {
        assertEquals(FULL, view(charge(3, CHARGE_FULL, 40), -1).appearance());
        assertEquals(FULL, view(charge(3, CHARGE_FULL, 40), START - 1).appearance());
        assertFalse(view(charge(3, CHARGE_FULL, 39), START + 40).visible());
    }

    @Test void aHeldFullChargeKeepsTheFullAppearanceOnLaterProgressPackets() {
        // The server sends CHARGE_PROGRESS again every four ticks after its single CHARGE_FULL.
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, START, true));
        assertTrue(playback.accept(charge(2, CHARGE_FULL, 40), 40, START + 40, true));
        assertTrue(playback.accept(charge(3, CHARGE_PROGRESS, 44), 44, START + 44, true));
        assertEquals(FULL, view(playback.active(), START + 44).appearance());
        assertEquals(1, view(playback.active(), START + 44).progress());
    }

    @Test void fillWidthsFollowLiveRatiosAcrossAndBeyondTheSixtyPercentSample() {
        assertEquals(0, view(charge(2, CHARGE_PROGRESS, 0), -1).fillWidth(395));
        assertEquals(98, view(charge(2, CHARGE_PROGRESS, 10), -1).fillWidth(395));
        assertEquals(237, view(charge(2, CHARGE_PROGRESS, 24), -1).fillWidth(395));
        assertEquals(355, view(charge(2, CHARGE_PROGRESS, 36), -1).fillWidth(395));
        assertEquals(395, view(charge(2, CHARGE_PROGRESS, 40), -1).fillWidth(395));
        assertEquals(395, view(charge(2, CHARGE_PROGRESS, Integer.MAX_VALUE), -1).fillWidth(395));
        assertEquals(0, view(charge(2, CHARGE_PROGRESS, 24), -1).fillWidth(-1));
        assertEquals(118, view(charge(2, CHARGE_PROGRESS, 24), -1).fillWidth(197));
    }

    @Test void scaledFillWidthsAreMonotonicAndStayInsideTheTrack() {
        for (int width : new int[] {1, 17, 40, 197, 395}) {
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
        Frame frame = charge(2, CHARGE_PROGRESS, 24);
        assertFalse(DimensionCutHud.sample(frame, START + 24, true, true).visible());
        assertFalse(DimensionCutHud.sample(frame, START + 24, false, false).visible());
        assertFalse(view(null, START).visible());
        assertEquals(0, DimensionCutHud.sample(frame, START + 24, true, true).fillWidth(395));
        assertTrue(view(frame, START + 24).visible());
    }

    @Test void cancelClearsTheHudAndDelayedProgressCannotResurrectIt() {
        assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, START, true));
        assertTrue(playback.accept(charge(2, CHARGE_PROGRESS, 24), 24, START + 24, true));
        assertTrue(playback.accept(charge(3, CHARGE_CANCEL, 25), 25, START + 25, true));
        assertFalse(view(playback.active(), START + 25).visible());
        assertFalse(playback.accept(charge(4, CHARGE_PROGRESS, 28), 28, START + 28, true));
        assertFalse(view(playback.active(), START + 28).visible());
    }

    @Test void bothCutBranchesHideTheHudImmediately() {
        for (byte branch : new byte[] {NORMAL, PERFECT}) {
            playback.disconnect();
            assertTrue(playback.accept(charge(1, CHARGE_START, 0), 0, START, true));
            Frame cut = new Frame(instance, 7, owner, "minecraft:overworld", source, 1, 2, CUT_START, branch,
                    START, START + 40, 0, branch == PERFECT ? 50 : 16, branch == PERFECT);
            assertTrue(playback.accept(cut, 40, START + 40, true));
            assertFalse(view(playback.active(), START + 40).visible());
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
