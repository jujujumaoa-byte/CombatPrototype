package dev.combatprototype.finisher;

/** Four swords, thrust then slash each. Milestones never apply health changes. */
public final class FinisherTimeline {
    public static int at(int action, int duration) {
        if (action < 0 || action >= 8 || duration < 36) throw new IllegalArgumentException("Eight actions in a timeline of at least 36 ticks");
        return (int) Math.ceil((12L + action * 3L) * duration / 36.0);
    }
    private FinisherTimeline() {}
}
