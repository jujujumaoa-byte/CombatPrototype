package dev.combatprototype.attack;

/** V0.9: full charge is the first of the configured consecutive server ticks. */
public final class BlackFlashWindow {
    public static boolean contains(int elapsed, int fullChargeTicks, int windowTicks) {
        long age = (long)elapsed - fullChargeTicks;
        return elapsed >= 0 && fullChargeTicks > 0 && windowTicks > 0 && age >= 0 && age < windowTicks;
    }
    private BlackFlashWindow() {}
}
