package dev.combatprototype.finisher;

/** Server tick score shared by damage, posing, rendering and sound. T0 is acceptance. */
public final class FinisherTimeline {
    private static final int[] PHASE_CUTS = {8, 12, 16, 20};
    private static final int[] STOP_CUTS = {10, 14, 18, 22, 26, 30, 35, 38};

    public static int actions(boolean stop) { return stop ? STOP_CUTS.length : PHASE_CUTS.length; }
    public static int duration(boolean stop) { return stop ? 62 : 36; }
    public static int arrival(boolean stop) { return stop ? 9 : 7; }
    public static int sheath(boolean stop) { return stop ? 51 : 27; }
    public static int settlement(boolean stop) { return stop ? 53 : 28; }
    public static boolean quiet(boolean stop, long age) { return stop && age >= 42 && age < 51; }
    public static boolean protectedAt(boolean stop, long age) {
        return age >= 0 && age <= settlement(stop) + 4;
    }
    public static int strike(boolean stop, int action) {
        int[] score = stop ? STOP_CUTS : PHASE_CUTS;
        if (action < 0 || action >= score.length) throw new IllegalArgumentException("Invalid sword-dance strike");
        return score[action];
    }

    // Legacy entry points also serve third-party timelines with custom presentation lengths.
    public static int at(int action, int duration) { return at(action, duration, 8); }
    public static int at(int action, int duration, int actions) {
        return at(action, duration, actions, arrival(actions == 8));
    }
    public static int at(int action, int duration, int actions, int travelTicks) {
        if ((actions != 4 && actions != 8) || duration < 36 || travelTicks < 0 || travelTicks >= duration)
            throw new IllegalArgumentException("Invalid finisher timeline");
        boolean stop = actions == 8;
        int hit = strike(stop, action);
        int arrival = arrival(stop);
        return travelTicks + (int) Math.round((hit - arrival) * (duration - travelTicks)
                / (double) (duration(stop) - arrival));
    }

    private FinisherTimeline() {}
}
