package dev.combatprototype.ultimate;

import dev.combatprototype.attack.BlackFlashWindow;

/** Charge windows and stage boundaries are server ticks. Resource poses are sampled within these stages. */
public final class BodyslamTimeline {
    public static final int FULL = 40, SUPER_WINDOW = 3;
    public static final int STARTUP_TICKS = 18, GRAB_AT = STARTUP_TICKS + 10;
    public static final int HEAD_AT = GRAB_AT + 12, DOWN_UNTIL = HEAD_AT + 8;
    public static final int NORMAL_IMPACT = DOWN_UNTIL + 23, SHOULDER_END = DOWN_UNTIL + 22;
    public static final int TOSS_END = SHOULDER_END + 15, ASCEND_END = TOSS_END + 28,
            ROTATE_END = ASCEND_END + 24, SUPER_IMPACT = ROTATE_END + 16;
    public static final int RECOVERY = 14;

    public enum Branch { NONE, NORMAL, SUPER, MISS }
    public enum Phase { CHARGING, STARTUP, GRAB, HEAD_STRIKE, TARGET_DOWN, NORMAL_GROUND_SLAM,
        SUPER_SHOULDER_CARRY, SUPER_TOSS, SUPER_ASCEND, SUPER_ROTATE, SUPER_DIVE, IMPACT, RECOVERY, END }

    public static Branch release(long started, long now) {
        if (now - started < FULL) return Branch.NONE;
        return BlackFlashWindow.contains(started + FULL, now, SUPER_WINDOW) ? Branch.SUPER : Branch.NORMAL;
    }

    public static Phase phase(Branch branch, long age) {
        if (age < STARTUP_TICKS) return Phase.STARTUP;
        if (age < GRAB_AT) return Phase.GRAB;
        if (branch == Branch.MISS) return age < GRAB_AT + RECOVERY ? Phase.RECOVERY : Phase.END;
        if (age < HEAD_AT) return Phase.HEAD_STRIKE;
        if (age < DOWN_UNTIL) return Phase.TARGET_DOWN;
        if (branch == Branch.NORMAL && age < NORMAL_IMPACT) return Phase.NORMAL_GROUND_SLAM;
        if (branch == Branch.SUPER) {
            if (age < SHOULDER_END) return Phase.SUPER_SHOULDER_CARRY;
            if (age < TOSS_END) return Phase.SUPER_TOSS;
            if (age < ASCEND_END) return Phase.SUPER_ASCEND;
            if (age < ROTATE_END) return Phase.SUPER_ROTATE;
            if (age < SUPER_IMPACT) return Phase.SUPER_DIVE;
        }
        int impact = impact(branch);
        if (age == impact) return Phase.IMPACT;
        return age < impact + RECOVERY ? Phase.RECOVERY : Phase.END;
    }

    public static int impact(Branch branch) { return branch == Branch.SUPER ? SUPER_IMPACT : NORMAL_IMPACT; }
    public static int stunned(Branch branch) { return branch == Branch.SUPER ? 100 : 60; }
    public static boolean cinematic(Phase phase) {
        return phase != Phase.CHARGING && phase != Phase.RECOVERY && phase != Phase.END;
    }
    public static double progress(double age, int first, int last) {
        return Math.clamp((age - first) / (last - first), 0, 1);
    }
    public static double spin(double age) {
        if (age <= ASCEND_END) return 0;
        if (age >= SUPER_IMPACT) return 1080;
        if (age < ROTATE_END) {
            double t = progress(age, ASCEND_END, ROTATE_END);
            return 360 * t * t;
        }
        double dive = progress(age, ROTATE_END, SUPER_IMPACT);
        return 360 + 480 * dive + 240 * dive * dive;
    }

    /** Clip lengths in ticks, excluding the following stage's entry frame. */
    public static int length(Branch branch, Phase stage) {
        return switch (stage) {
            case STARTUP -> STARTUP_TICKS;
            case GRAB -> GRAB_AT - STARTUP_TICKS;
            case HEAD_STRIKE -> HEAD_AT - GRAB_AT;
            case TARGET_DOWN -> DOWN_UNTIL - HEAD_AT;
            case NORMAL_GROUND_SLAM -> NORMAL_IMPACT - DOWN_UNTIL;
            case SUPER_SHOULDER_CARRY -> SHOULDER_END - DOWN_UNTIL;
            case SUPER_TOSS -> TOSS_END - SHOULDER_END;
            case SUPER_ASCEND -> ASCEND_END - TOSS_END;
            case SUPER_ROTATE -> ROTATE_END - ASCEND_END;
            case SUPER_DIVE -> SUPER_IMPACT - ROTATE_END;
            case IMPACT -> 1;
            case RECOVERY -> branch == Branch.MISS ? RECOVERY : RECOVERY - 1;
            default -> 1;
        };
    }
    public static double smooth(double t) {
        t = Math.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }
    private BodyslamTimeline() {}
}
