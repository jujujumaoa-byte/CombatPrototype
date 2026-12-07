package dev.combatprototype.attack;

/** Server elapsed ticks only; the early inclusive boundary also counts as a charged attack. */
public final class BlackFlashWindow {
    public static boolean contains(int elapsed, int fullChargeTicks, int radius) {
        return elapsed >= 0 && fullChargeTicks > 0 && radius >= 0
                && Math.abs((long) elapsed - fullChargeTicks) <= radius;
    }
    private BlackFlashWindow() {}
}
