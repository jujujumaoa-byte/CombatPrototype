package dev.combatprototype.attack;

import java.util.function.Predicate;

public enum PunchPrototype {
    NEUTRAL(3, 3, 4, 0, 0, 2.5, 1.5, 0.2, 4, 2),
    FORWARD(4, 4, 5, 1, 0, 3, 2, 0.5, 5, 2),
    LEFT(3, 3, 5, 0, 0.8, 2.5, 2.5, 0.2, 4, 2),
    RIGHT(3, 3, 5, 0, -0.8, 2.5, 2.5, 0.2, 4, 2),
    BACK(2, 3, 5, -0.8, 0, 2.5, 1.5, 0.7, 3, 1),
    SPRINT(6, 6, 9, 2, 0, 3, 2.5, 1.5, 7, 1),
    CHARGED(3, 4, 9, 0, 0, 2.5, 1.5, 0.2, 4, 1);

    public static final long TAP_NANOS = 500_000_000L;
    public static final long TICK_NANOS = 50_000_000L;
    private static final long HOLD_SKEW_NANOS = 150_000_000L;
    public static final int FULL_TICKS = 50, BUFFER_TICKS = 4;
    public static final int FORWARD_KEY = 1, BACK_KEY = 2, LEFT_KEY = 4, RIGHT_KEY = 8;
    public final float damage;
    public final int startup, recovery, stagger, linkAdvance;
    public final double forward, left, depth, width, knockback;

    PunchPrototype(float damage, int startup, int recovery, double forward, double left,
                   double depth, double width, double knockback, int stagger, int linkAdvance) {
        this.damage = damage;
        this.startup = startup;
        this.recovery = recovery;
        this.forward = forward;
        this.left = left;
        this.depth = depth;
        this.width = width;
        this.knockback = knockback;
        this.stagger = stagger;
        this.linkAdvance = linkAdvance;
    }

    public boolean light() { return this != SPRINT && this != CHARGED; }
    public int cycle() { return startup + 1 + recovery; }
    public int minimumCycle() { return cycle() - linkAdvance; }

    public enum Stage { STARTUP, COMMITTED, ACTIVE, RECOVERY, HARD_RECOVERY, LINK }

    static final class Timing {
        Selection selection;
        int startup, cycle;
        private final boolean chargedSword;
        private int minimumCycle;
        private boolean changed, struck, resolving, confirmed, canceled;

        Timing(Selection selection, boolean chargedSword) {
            this.selection = selection;
            this.chargedSword = chargedSword;
            var move = selection == null ? null : selection.move();
            startup = move == null ? 6 : move.startup;
            cycle = move == null ? 12 : move.cycle();
            minimumCycle = move == null ? cycle - 1 : move.minimumCycle();
        }

        boolean heavy() { return selection == null ? chargedSword : !selection.move().light(); }
        boolean confirmed() { return confirmed; }
        boolean canceled() { return canceled; }

        long link() {
            int advance = selection == null ? 1 : selection.move().linkAdvance;
            return confirmed && !canceled ? Math.max(minimumCycle, cycle - advance) : cycle;
        }

        Stage stage(long age) {
            if (resolving || !canceled && age >= startup && (!struck || age == startup)) return Stage.ACTIVE;
            if (age >= link()) return Stage.LINK;
            if (canceled) return Stage.HARD_RECOVERY;
            if (age < startup) return heavy() && age == startup - 1 ? Stage.COMMITTED : Stage.STARTUP;
            return age >= cycle - 2 ? Stage.HARD_RECOVERY : Stage.RECOVERY;
        }

        boolean committed(long age) {
            var stage = stage(age);
            return stage == Stage.COMMITTED || stage == Stage.ACTIVE;
        }

        boolean redirect(long age, Selection next) {
            if (selection == null || heavy() || changed || struck || canceled || age < 1 || age > 2 || age >= startup
                    || !next.move().light() || next.equals(selection)) return false;
            changed = true;
            selection = next;
            var move = next.move();
            startup = Math.max(startup, move.startup);
            int redirectedCycle = startup + 1 + move.recovery;
            cycle = Math.max(cycle, redirectedCycle);
            minimumCycle = Math.max(minimumCycle, redirectedCycle - move.linkAdvance);
            return true;
        }

        boolean beginStrike(long age) {
            if (canceled || struck || age < startup) return false;
            struck = resolving = true;
            return true;
        }

        void confirm(boolean effective) { if (struck && !canceled) confirmed |= effective; }
        void endStrike() { resolving = false; }

        boolean cancel(long age) {
            if (canceled || committed(age)) return false;
            canceled = true;
            return true;
        }
    }

    static final class InputBuffer<Intent> {
        private Intent intent;
        private long expires;

        boolean offer(Intent next, long now) {
            if (peek(now) != null) return false;
            intent = next;
            expires = now + BUFFER_TICKS;
            return true;
        }

        Intent peek(long now) {
            if (now > expires) intent = null;
            return intent;
        }

        void clear() { intent = null; }

        void discardIf(Predicate<Intent> condition) {
            if (intent != null && condition.test(intent)) clear();
        }
    }

    public record Selection(PunchPrototype move, double forward, double left) {
        double stepScale(boolean groundedAtRelease, boolean groundedAtStrike) {
            return groundedAtRelease && groundedAtStrike ? 1.0 : 0.5;
        }
    }

    public static Selection select(int keys, boolean sprinting) {
        int forward = axis(keys, FORWARD_KEY, BACK_KEY), left = axis(keys, LEFT_KEY, RIGHT_KEY);
        if (forward < 0) return new Selection(BACK, BACK.forward * (left == 0 ? 1 : Math.sqrt(0.5)), left * (left == 0 ? 0 : 0.8 * Math.sqrt(0.5)));
        if (left != 0) {
            var side = left > 0 ? LEFT : RIGHT;
            double diagonal = forward == 0 ? 0 : 0.8 * Math.sqrt(0.5);
            return new Selection(side, diagonal, diagonal == 0 ? side.left : left * diagonal);
        }
        var move = forward > 0 ? (sprinting ? SPRINT : FORWARD) : NEUTRAL;
        return new Selection(move, move.forward, 0);
    }

    private static int axis(int keys, int positive, int negative) {
        return ((keys & positive) != 0 ? 1 : 0) - ((keys & negative) != 0 ? 1 : 0);
    }

    public static boolean isLong(long heldNanos) { return heldNanos > TAP_NANOS; }

    public static long verifiedHold(long clientNanos, long serverNanos) {
        if (clientNanos < 0 || serverNanos < 0 || Math.abs(clientNanos - serverNanos) > HOLD_SKEW_NANOS) return -1;
        return clientNanos;
    }

    public static double confirmedChargeTicks(int progress, long clientNanos, long serverNanos) {
        long verified = verifiedHold(clientNanos, serverNanos);
        if (verified < 0) return 0;
        return Math.min(Math.max(0, progress), Math.min(verified, serverNanos) / (double) TICK_NANOS);
    }

    public record Charge(float damage, double score, double rage, double knockback, boolean full) {}

    public static Charge charge(double ticks) {
        double progress = Math.clamp((ticks - 10.0) / (FULL_TICKS - 10.0), 0, 1);
        double weight = progress * progress;
        return new Charge((float) (3 + 7 * weight), 25 + 35 * weight, 20 + 25 * weight,
                0.2 + 1.3 * weight, progress == 1);
    }
}
