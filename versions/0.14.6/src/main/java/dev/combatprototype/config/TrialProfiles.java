package dev.combatprototype.config;

/** Synced server settings. Each gameplay experiment can be compared independently. */
public final class TrialProfiles {
    public enum Profile { A, B }

    public static boolean fastSlam() { return CombatConfig.SLAM_PROFILE.get() == Profile.B; }
    public static boolean singleBlackFollowup() { return CombatConfig.BLACK_FOLLOWUP_PROFILE.get() == Profile.B; }
    public static boolean earlyCrossbow() { return CombatConfig.CROSSBOW_PROFILE.get() == Profile.B; }

    private TrialProfiles() {}
}
