package dev.combatprototype.ultimate;

/** A cast keeps one authoritative schedule from charge through the last client pose. */
public enum BodyslamTimeline {
    A(18, 28, 40, 48, 71, 70, 85, 113, 137, 153, 14, 14, 60, 100),
    B(7, 16, 23, 30, 30, 47, 53, 87, 94, 115, 18, 10, 40, 60);

    public static final int FULL = 40, SUPER_WINDOW = 3;
    public final int approach, grab, head, split, normalImpact, shoulderEnd, tossEnd, ascendEnd, rotateEnd, superImpact;
    private final int recovery, missRecovery, normalStun, superStun;

    BodyslamTimeline(int approach, int grab, int head, int split, int normalImpact, int shoulderEnd, int tossEnd,
                     int ascendEnd, int rotateEnd, int superImpact, int recovery, int missRecovery,
                     int normalStun, int superStun) {
        this.approach = approach;
        this.grab = grab;
        this.head = head;
        this.split = split;
        this.normalImpact = normalImpact;
        this.shoulderEnd = shoulderEnd;
        this.tossEnd = tossEnd;
        this.ascendEnd = ascendEnd;
        this.rotateEnd = rotateEnd;
        this.superImpact = superImpact;
        this.recovery = recovery;
        this.missRecovery = missRecovery;
        this.normalStun = normalStun;
        this.superStun = superStun;
    }

    public enum Branch { NONE, NORMAL, SUPER, MISS }
    public enum Phase { CHARGING, STARTUP, GRAB, HEAD_STRIKE, TARGET_DOWN, NORMAL_GROUND_SLAM,
        SUPER_SHOULDER_CARRY, SUPER_TOSS, SUPER_ASCEND, SUPER_ROTATE, SUPER_DIVE, IMPACT, RECOVERY, END }

    public static Branch release(long started, long now) {
        long charge = now - started;
        if (charge < FULL) return Branch.NONE;
        return charge < FULL + SUPER_WINDOW ? Branch.SUPER : Branch.NORMAL;
    }

    public Phase phase(Branch branch, long age) {
        if (age < approach) return Phase.STARTUP;
        if (age < grab) return Phase.GRAB;
        if (branch == Branch.MISS) return age < end(branch) ? Phase.RECOVERY : Phase.END;
        if (age < head) return Phase.HEAD_STRIKE;
        if (age < split) return Phase.TARGET_DOWN;
        if (branch == Branch.NORMAL && age < normalImpact) return Phase.NORMAL_GROUND_SLAM;
        if (branch == Branch.SUPER) {
            if (age < shoulderEnd) return Phase.SUPER_SHOULDER_CARRY;
            if (age < tossEnd) return Phase.SUPER_TOSS;
            if (age < ascendEnd) return Phase.SUPER_ASCEND;
            if (age < rotateEnd) return Phase.SUPER_ROTATE;
            if (age < superImpact) return Phase.SUPER_DIVE;
        }
        if (age == impact(branch)) return Phase.IMPACT;
        return age < end(branch) ? Phase.RECOVERY : Phase.END;
    }

    public int impact(Branch branch) { return branch == Branch.SUPER ? superImpact : normalImpact; }
    public int stunned(Branch branch) { return branch == Branch.SUPER ? superStun : normalStun; }
    public int end(Branch branch) { return branch == Branch.MISS ? grab + missRecovery : this == B && branch == Branch.SUPER ? 162 : impact(branch) + recovery; }
    public boolean locksMotion(Branch branch, Phase phase) {
        return branch != Branch.NONE && phase != Phase.END
                && (phase != Phase.RECOVERY || branch == Branch.MISS && this == B);
    }
    public static boolean cinematic(Phase phase) {
        return phase != Phase.CHARGING && phase != Phase.RECOVERY && phase != Phase.END;
    }

    public static double progress(double age, int first, int last) {
        return last <= first ? (age < first ? 0 : 1) : Math.clamp((age - first) / (last - first), 0, 1);
    }

    public double spin(double age) {
        if (this == B) {
            double u = progress(age, tossEnd, ascendEnd);
            // Constant angle throughout the apex and vertical descent.
            return 1080 * smooth(u);
        }
        if (age <= ascendEnd) return 0;
        if (age >= superImpact) return 1080;
        if (age < rotateEnd) {
            double t = progress(age, ascendEnd, rotateEnd);
            return 360 * t * t;
        }
        double dive = progress(age, rotateEnd, superImpact);
        return 360 + 480 * dive + 240 * dive * dive;
    }

    /** Clip lengths in ticks, excluding the following stage's entry frame. */
    public int length(Branch branch, Phase stage) {
        return switch (stage) {
            case STARTUP -> approach;
            case GRAB -> grab - approach;
            case HEAD_STRIKE -> head - grab;
            case TARGET_DOWN -> split - head;
            case NORMAL_GROUND_SLAM -> normalImpact - split;
            case SUPER_SHOULDER_CARRY -> shoulderEnd - split;
            case SUPER_TOSS -> tossEnd - shoulderEnd;
            case SUPER_ASCEND -> ascendEnd - tossEnd;
            case SUPER_ROTATE -> rotateEnd - ascendEnd;
            case SUPER_DIVE -> superImpact - rotateEnd;
            case IMPACT -> 1;
            case RECOVERY -> branch == Branch.MISS ? missRecovery : end(branch) - impact(branch) - 1;
            default -> 1;
        };
    }

    public static double smooth(double t) {
        t = Math.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
