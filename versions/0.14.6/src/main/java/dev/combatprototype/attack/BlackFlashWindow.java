package dev.combatprototype.attack;

/** First full server tick, inclusive, followed by the remaining real ticks in the window. */
public final class BlackFlashWindow {
    public static boolean contains(long firstFullTick, long now, int windowTicks) {
        return firstFullTick >= 0 && now >= firstFullTick && now - firstFullTick < windowTicks;
    }
    private BlackFlashWindow() {}
}
