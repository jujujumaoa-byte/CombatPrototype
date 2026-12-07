package dev.combatprototype.defense;

/** One opportunity, owned by the original time-stop source and the defender UUID. */
final class CounterStopWindow {
    enum Stage { UNAVAILABLE, OFFERED, WINDOW, FAILED, WON }
    private Stage stage;
    private long ends;

    CounterStopWindow(boolean offered) { stage = offered ? Stage.OFFERED : Stage.UNAVAILABLE; }

    Stage stage(long now) {
        if (stage == Stage.WINDOW && now >= ends) stage = Stage.FAILED;
        return stage;
    }
    boolean press(long now, int duration) {
        if (stage(now) != Stage.OFFERED) return false;
        stage = Stage.WINDOW;
        ends = now + duration;
        return true;
    }
    int remaining(long now) { return stage(now) == Stage.WINDOW ? (int) (ends - now) : 0; }
    void win() { stage = Stage.WON; }
    void invalidateWindow() { if (stage == Stage.WINDOW) stage = Stage.FAILED; }
    boolean owesPenalty() { return stage == Stage.WINDOW || stage == Stage.FAILED; }
}
