package dev.combatprototype.visuals.client;

/** Client presentation timing for the existing main-hand-side family. All clocks are renderable game ticks. */
final class SwordChargePose {
    enum Stage { IDLE, CHARGE_START, CHARGE_HOLD, RELEASE_TRANSITION, SLASH, RECOVERY, CANCEL_TRANSITION }

    enum Phase {
        CHARGE_START("charge_start", .4), CHARGE_LOOP("charge_loop", 5.6),
        CHARGE_READY("charge_ready", .3), CHARGE_HOLD("charge_hold", 2),
        SLASH("great_slash", .1), RECOVER("recover", .55);

        final String segment;
        final double baselineSeconds;

        Phase(String segment, double baselineSeconds) {
            this.segment = segment;
            this.baselineSeconds = baselineSeconds;
        }
    }

    enum Branch {
        MAIN_HAND_SIDE;

        String clip(Phase phase) {
            return "sword_" + phase.segment;
        }
    }

    record Key(Phase phase, double fraction) {}
    sealed interface Pose permits Frame, Blend {}
    record Frame(Key key) implements Pose {}
    record Blend(Pose from, Pose to, float weight) implements Pose {}
    record Sample(Stage stage, Branch branch, boolean left, Pose pose, Key key) {}

    private static final double TRANSITION_TICKS = 2;
    private static final double CANCEL_TICKS = 5;
    private static final double CONFIRM_TIMEOUT_TICKS = 30;
    private static final double INACTIVE_GRACE_TICKS = 2;
    private static final Key START = new Key(Phase.CHARGE_START, 0);
    private static final Key SLASH_START = new Key(Phase.SLASH, 0);

    private long token;
    private Branch branch = Branch.MAIN_HAND_SIDE;
    private boolean left;
    private Stage stage = Stage.IDLE;
    private double began;
    private double slashTicks = 2, recoveryTicks = 11;
    private Pose origin;
    private boolean awaitingWindup, slashNeedsFrame;
    private double windupEnded = Double.POSITIVE_INFINITY;

    long token() {
        return token;
    }

    Branch branch() { return branch; }

    boolean charging() {
        return stage == Stage.CHARGE_START || stage == Stage.CHARGE_HOLD;
    }

    boolean accepts(long press) {
        return press > token;
    }

    void begin(long press, boolean leftHand, double now, Sample previous) {
        if (!accepts(press)) return;
        token = press;
        branch = Branch.MAIN_HAND_SIDE;
        left = leftHand;
        stage = Stage.CHARGE_START;
        began = now;
        awaitingWindup = false;
        origin = previous != null && previous.left() == left ? previous.pose() : null;
        windupEnded = Double.POSITIVE_INFINITY;
    }

    void stopCharging(double now, Key charge, boolean mayBeFull) {
        if (!charging()) return;
        origin = sample(now, charge).pose();
        began = now;
        stage = mayBeFull ? Stage.RELEASE_TRANSITION : Stage.CANCEL_TRANSITION;
        awaitingWindup = mayBeFull;
    }

    void awaitConfirmation(long press, double now) {
        if (token != press || stage != Stage.RELEASE_TRANSITION || !awaitingWindup) return;
        awaitingWindup = false;
        began = now;
    }

    void endWindup(long press, double now) {
        if (press == token && stage == Stage.RELEASE_TRANSITION) windupEnded = now;
    }

    boolean confirmSlash(long press, double now, boolean leftHand, Key charge, double strike, double recover) {
        if (accepts(press)) {
            begin(press, leftHand, now, null);
            origin = null;
        } else if (press == token && (charging() || stage == Stage.RELEASE_TRANSITION)) {
            origin = sample(now, charge).pose();
        } else {
            return false;
        }
        slashTicks = strike;
        recoveryTicks = recover;
        stage = Stage.SLASH;
        began = now;
        awaitingWindup = false;
        slashNeedsFrame = true;
        return true;
    }

    void beginRenderedSlash(double now) {
        if (stage != Stage.SLASH || !slashNeedsFrame) return;
        began = now;
        slashNeedsFrame = false;
    }

    void cancel(double now, Key charge) {
        if (stage == Stage.IDLE || stage == Stage.CANCEL_TRANSITION) return;
        Sample current = sample(now, charge);
        origin = current == null ? null : current.pose();
        stage = Stage.CANCEL_TRANSITION;
        began = now;
        awaitingWindup = false;
    }

    void clear() {
        stage = Stage.IDLE;
        origin = null;
        awaitingWindup = false;
        slashNeedsFrame = false;
        windupEnded = Double.POSITIVE_INFINITY;
    }

    void thaw(long ticks) {
        began += ticks;
        windupEnded += ticks;
    }

    Sample sample(double now, Key charge) {
        double age = stage == Stage.SLASH && slashNeedsFrame ? 0 : Math.max(0, now - began);
        return switch (stage) {
            case IDLE -> null;
            case CHARGE_START, CHARGE_HOLD -> {
                Key at = charge == null ? START : charge;
                Stage phase = at.phase() == Phase.CHARGE_START ? Stage.CHARGE_START : Stage.CHARGE_HOLD;
                yield draw(phase, at, mix(origin, new Frame(at), smooth(age / TRANSITION_TICKS)));
            }
            case RELEASE_TRANSITION -> draw(stage, SLASH_START,
                    mix(origin, new Frame(SLASH_START), awaitingWindup ? 0 : smooth(age / TRANSITION_TICKS)));
            case SLASH -> {
                if (age >= slashTicks) yield recover(age - slashTicks);
                Key at = new Key(Phase.SLASH, age / slashTicks);
                // If confirmation follows the inactive update in the same tick, preserve the visible
                // source for the first half tick. The authored strike still runs on its original clock.
                yield draw(stage, at, mix(origin, new Frame(at), smooth(age * 2)));
            }
            case RECOVERY -> recover(age);
            case CANCEL_TRANSITION -> age >= CANCEL_TICKS || origin == null ? null
                    : draw(stage, null, mix(origin, null, smooth(age / CANCEL_TICKS)));
        };
    }

    void tick(double now, Key charge) {
        if (charging()) {
            if (charge != null && charge.phase() != Phase.CHARGE_START) stage = Stage.CHARGE_HOLD;
            if (now - began >= TRANSITION_TICKS) origin = null;
        } else if (stage == Stage.RELEASE_TRANSITION && (now - windupEnded >= INACTIVE_GRACE_TICKS
                || now - began >= (awaitingWindup ? INACTIVE_GRACE_TICKS : CONFIRM_TIMEOUT_TICKS))) {
            cancel(now, charge);
        } else if (stage == Stage.SLASH && !slashNeedsFrame && now - began >= slashTicks) {
            began += slashTicks;
            origin = null;
            stage = Stage.RECOVERY;
        }
        if ((stage == Stage.RECOVERY || stage == Stage.CANCEL_TRANSITION) && sample(now, charge) == null) clear();
    }

    private Sample recover(double age) {
        if (age >= recoveryTicks) return null;
        Key at = new Key(Phase.RECOVER, age / recoveryTicks);
        return draw(Stage.RECOVERY, at, mix(new Frame(at), null, 1 - smooth((recoveryTicks - age) / 2)));
    }

    private Sample draw(Stage phase, Key at, Pose pose) {
        return new Sample(phase, branch, left, pose, at);
    }

    private static Pose mix(Pose from, Pose to, float weight) {
        if (weight <= 0) return from == null ? to : from;
        if (weight >= 1 || from == null || from.equals(to)) return to;
        return new Blend(from, to, weight);
    }

    private static float smooth(double amount) {
        float t = (float) Math.clamp(amount, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
