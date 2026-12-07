package dev.combatprototype.finisher;

/** Four swords, thrust then slash each. Milestones never apply health changes. */
public final class FinisherTimeline {
    public static int actions(boolean timeStop) { return timeStop ? 8 : 4; }
    public static int at(int action, int duration) {
        return at(action, duration, 8);
    }
    public static int at(int action, int duration, int actions) {
        if (actions != 4 && actions != 8 || action < 0 || action >= actions || duration < 36)
            throw new IllegalArgumentException("Four or eight actions in a timeline of at least 36 ticks");
        // Keep the first sword appearance and final cue aligned to the existing choreography.
        int slot = actions == 4 ? action * 2 : action;
        return (int) Math.ceil((12L + slot * 3L) * duration / 36.0);
    }
    private FinisherTimeline() {}
}
