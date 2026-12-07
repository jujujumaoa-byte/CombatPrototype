package dev.combatprototype.client;

import dev.combatprototype.attack.BlackFlashWindow;
import dev.combatprototype.dimensioncut.DimensionCutSession;

/** Pure HUD selection from accepted milestones and received server time; never predicts combat time. */
public final class DimensionCutHud {
    public static final int TEXTURE_WIDTH = 512, TEXTURE_HEIGHT = 96;
    // Original P0 pixels: the full track is [79, 474), and the 60% sample fills [79, 316).
    public static final int FILL_X = 79, FILL_Y = 40, FILL_WIDTH = 395, FILL_HEIGHT = 17;
    public static final int PROGRESS_SAMPLE_WIDTH = 237;

    public enum Appearance {
        HIDDEN(null), EMPTY("empty.png"), PROGRESS("progress.png"), FULL("full.png"),
        PERFECT_WINDOW("perfect-window.png");

        private final String file;
        Appearance(String file) { this.file = file; }
        public String texturePath() { return file == null ? null : "textures/gui/dimension_cut/" + file; }
    }

    public record View(Appearance appearance, double progress) {
        public boolean visible() { return appearance != Appearance.HIDDEN; }
        public int fillWidth(int trackWidth) {
            if (!visible() || trackWidth <= 0 || !Double.isFinite(progress)) return 0;
            return (int) Math.floor(trackWidth * Math.clamp(progress, 0, 1));
        }
    }

    private static final View HIDDEN = new View(Appearance.HIDDEN, 0);

    /** serverTick is the latest received beacon, or -1 without a current clock handshake. */
    public static View sample(DimensionCutPlayback.Frame frame, long serverTick, boolean validOwner, boolean hideGui) {
        if (frame == null || !validOwner || hideGui || !DimensionCutPlayback.valid(frame) || !frame.charging()) return HIDDEN;
        if (frame.stage() == DimensionCutPlayback.CHARGE_START) return new View(Appearance.EMPTY, 0);

        long elapsed = frame.elapsedTicks();
        boolean clockKnown = serverTick >= frame.startTick();
        if (clockKnown) elapsed = Math.max(elapsed, serverTick - frame.startTick());
        double progress = Math.clamp((double) elapsed / frame.durationTicks(), 0, 1);
        // After CHARGE_FULL, the server continues sending progress milestones for an overheld charge.
        if (frame.stage() == DimensionCutPlayback.CHARGE_PROGRESS && frame.elapsedTicks() < frame.durationTicks())
            return new View(Appearance.PROGRESS, progress);
        if (frame.elapsedTicks() < frame.durationTicks()) return HIDDEN;

        // DimensionCutSession.release uses this same inclusive-start/exclusive-end server rule.
        // Without a current beacon, show full rather than leave an unconfirmed perfect window open.
        boolean perfect = clockKnown && BlackFlashWindow.contains(frame.durationTicks(), elapsed,
                DimensionCutSession.PERFECT_WINDOW_TICKS);
        return new View(perfect ? Appearance.PERFECT_WINDOW : Appearance.FULL, 1);
    }

    private DimensionCutHud() {}
}
