package dev.combatprototype.defense;

/**
 * One player's server-owned parry clock. Call only on the server thread using one monotonic
 * game-tick clock, never wall-clock milliseconds or an unvalidated client timestamp.
 * Historical input/damage ticks must already be mapped and bounded by the server clock synchronizer.
 * A reservation must be committed only after the selected real effect has started successfully.
 */
public final class ParryTimeline {
    public enum State { IDLE, WINDOW, ACTIVATING, ACTIVE, COOLDOWN }
    public enum PressResult { OPENED, CANCEL_REQUESTED, IGNORED }

    /** Identity is significant: an old/forged equivalent activation cannot commit a later attempt. */
    public static final class Activation {
        private final long id, token;
        private final ParryOutcome outcome;
        private boolean derivedStarted;
        private int cost;
        private boolean bodyslamMiss;
        private int killCredit;
        private boolean playerKill;
        private boolean cooldownReset;
        private boolean ratedTimeStop;
        private Activation(long id, long token, ParryOutcome outcome) {
            this.id = id; this.token = token; this.outcome = outcome;
        }
        public long id() { return id; }
        public long token() { return token; }
        public ParryOutcome outcome() { return outcome; }
    }

    private final int timeStopLast, phaseLast, windowLast, failureCooldown;
    private final int timeStopCooldown, phaseCooldown, dodgeCooldown;
    private State state = State.IDLE;
    private long lastToken, windowToken, nextActivationId, windowStarted, cooldownStarted;
    private long observedTick;
    private long availableFrom = Long.MIN_VALUE;
    private boolean observed;
    private int cooldownDuration;
    private long refundUntil = Long.MIN_VALUE;
    private long cooldownPausedAt = Long.MAX_VALUE;
    private Activation pending, active, ended;
    private long endedAt;

    public ParryTimeline() { this(2, 13, 30, 20, 500, 300, 200); }

    public ParryTimeline(int timeStopLast, int phaseLast, int windowLast, int failureCooldown, int successCooldown) {
        this(timeStopLast, phaseLast, windowLast, failureCooldown, successCooldown, successCooldown, successCooldown);
    }

    public ParryTimeline(int timeStopLast, int phaseLast, int windowLast, int failureCooldown,
                         int timeStopCooldown, int phaseCooldown, int dodgeCooldown) {
        if (timeStopLast < 0 || phaseLast <= timeStopLast || windowLast <= phaseLast
                || failureCooldown < 0 || timeStopCooldown < 0 || phaseCooldown < 0 || dodgeCooldown < 0)
            throw new IllegalArgumentException("Ordered parry windows and nonnegative cooldowns are required");
        this.timeStopLast = timeStopLast; this.phaseLast = phaseLast; this.windowLast = windowLast;
        this.failureCooldown = failureCooldown;
        this.timeStopCooldown = timeStopCooldown; this.phaseCooldown = phaseCooldown; this.dodgeCooldown = dodgeCooldown;
    }

    /** Even a fresh press rejected during a window/cooldown consumes its token; it cannot replay later. */
    public PressResult press(long token, long now) {
        return pressAt(token, now, now);
    }

    /** Consume a routed use edge without opening/canceling a parry or changing its deadlines. */
    public boolean consumePress(long token, long now) {
        if (token <= 0 || token <= lastToken || !advance(now)) return false;
        lastToken = token;
        return true;
    }

    /**
     * Open using a validated historical input tick while advancing only the receipt clock.
     * The caller may reserve one historical damage immediately, before advancing this newly opened
     * window again. Its original deadline is retained even when already past at receipt time.
     */
    public PressResult pressAt(long token, long inputTick, long now) {
        if (token <= 0 || token <= lastToken || !advance(now)) return PressResult.IGNORED;
        lastToken = token;
        if (state == State.ACTIVE)
            return active.outcome == ParryOutcome.TIME_STOP || active.outcome == ParryOutcome.PHASE
                    ? PressResult.CANCEL_REQUESTED : PressResult.IGNORED;
        if (state != State.IDLE || inputTick > now || inputTick < availableFrom) return PressResult.IGNORED;
        windowStarted = inputTick;
        windowToken = token;
        state = State.WINDOW;
        return PressResult.OPENED;
    }

    /** Reserve before calling external effect providers, so nested damage cannot activate twice. */
    public Activation reserve(long now, boolean fallDamage) {
        if (!advance(now) || state != State.WINDOW) return null;
        return reserveAt(now, now, fallDamage);
    }

    /**
     * Reserve a real historical hit without rewinding the monotonic receipt clock or treating the
     * receipt delay as time inside the parry window. Call advance after an unsuccessful history scan.
     */
    public Activation reserveAt(long hitTick, long now, boolean fallDamage) {
        if (!observe(now) || state != State.WINDOW || hitTick < windowStarted || hitTick > now) return null;
        long age = elapsed(hitTick, windowStarted);
        if (age > windowLast) return null;
        ParryOutcome outcome = fallDamage ? ParryOutcome.DODGE
                : age <= timeStopLast ? ParryOutcome.TIME_STOP : age <= phaseLast ? ParryOutcome.PHASE : ParryOutcome.DODGE;
        nextActivationId = nextActivationId == Long.MAX_VALUE ? 1 : nextActivationId + 1;
        pending = new Activation(nextActivationId, windowToken, outcome);
        state = State.ACTIVATING;
        return pending;
    }

    /** An unavailable or failed effect must call abort instead: no imaginary success or immunity. */
    public boolean commit(Activation activation, long now) {
        return commit(activation, now, false);
    }

    boolean commit(Activation activation, long now, boolean rated) {
        if (activation == null || state != State.ACTIVATING || pending != activation || !observe(now)) return false;
        activation.cooldownReset = rated;
        active = activation;
        pending = null;
        state = State.ACTIVE;
        return true;
    }

    /** Retain the original window/time; repeated unavailable callbacks cannot extend it. */
    public boolean abort(Activation activation, long now) {
        if (activation == null || state != State.ACTIVATING || pending != activation || !observe(now)) return false;
        pending = null;
        state = State.WINDOW;
        expire(now);
        return true;
    }

    Activation activeActivation() { return active; }

    boolean markDerived(Activation activation, long now) {
        if (activation == null || active != activation || state != State.ACTIVE || !observe(now)) return false;
        return markDerived(activation,now,0);
    }
    boolean markDerived(Activation activation,long now,int cost) {
        if (activation==null || activation!=active || state!=State.ACTIVE || !observe(now)) return false;
        activation.cost=Math.max(cost,activation.cost);
        activation.derivedStarted = true;
        activation.killCredit = 0;
        activation.playerKill = false;
        return true;
    }

    boolean markBodyslamMiss(Activation activation, long now) {
        if (activation == null || active != activation || state != State.ACTIVE || activation.outcome != ParryOutcome.TIME_STOP
                || activation.bodyslamMiss || !observe(now)) return false;
        activation.bodyslamMiss = true;
        return true;
    }

    /** Invoke after the real effect has actually ended, whether naturally or by a cancel press. */
    public boolean effectEnded(long now) {
        if (state != State.ACTIVE || !observe(now)) return false;
        if (active.ratedTimeStop) {
            clear();
            return true;
        }
        boolean refundable = !active.derivedStarted;
        int duration = contribution(active);
        int credit = active.killCredit;
        boolean playerKill = active.playerKill;
        ended=active; endedAt=now;
        active = null;
        int remaining = Math.max(duration, cooldownRemaining(now));
        replaceCooldown(now, playerKill ? 0 : Math.max(0, remaining - credit), false);
        if (refundable && !playerKill && duration > credit)
            refundUntil = saturatingAdd(cooldownTick(now), duration - credit);
        return true;
    }

    private int contribution(Activation activation) {
        if (activation.cooldownReset || activation.ratedTimeStop) return 0;
        int duration = switch (activation.outcome) {
            case TIME_STOP -> timeStopCooldown;
            case PHASE -> phaseCooldown;
            case DODGE -> dodgeCooldown;
        };
        if (!activation.derivedStarted) duration /= 2;
        if (activation.cost>0) duration=activation.cost;
        return duration;
    }

    /** An active cast owns a prospective balance until its real effect ends. Its balance cannot tick down. */
    int ordinaryBalance(long now) {
        if (active == null) return cooldownRemaining(now);
        if (active.playerKill) return 0;
        return Math.max(0, Math.max(contribution(active), cooldownRemaining(now)) - active.killCredit);
    }

    boolean refundKill(long now, int ticks, boolean playerKill) {
        if (!advance(now)) return false;
        if (active != null) {
            // Defer both the refund and the player clear. A later derived skill revokes them.
            int budget = contribution(active) - active.killCredit;
            if (active.derivedStarted || active.playerKill || budget <= 0) return false;
            if (playerKill) active.playerKill = true;
            else active.killCredit += Math.min(budget, ticks);
            return true;
        }
        if (state != State.COOLDOWN || refundableRemaining(now) == 0) return false;
        int credit = playerKill ? 0 : Math.max(0, refundableRemaining(now) - ticks);
        replaceCooldown(now, playerKill ? 0 : Math.max(0, cooldownRemaining(now) - ticks), false);
        if (credit > 0) refundUntil = saturatingAdd(cooldownTick(now), credit);
        return true;
    }

    int refundableRemaining(long now) {
        return (int) Math.min(Integer.MAX_VALUE, elapsed(refundUntil, cooldownTick(now)));
    }

    /** Only the countdown uses this clock. Input/damage windows always use real server ticks. */
    void pauseCooldown(long now, boolean paused) {
        if (!advance(now)) return;
        if (paused && cooldownPausedAt == Long.MAX_VALUE) cooldownPausedAt = now;
        else if (!paused && cooldownPausedAt != Long.MAX_VALUE) {
            long held = elapsed(now, cooldownPausedAt);
            if (cooldownDuration > 0) cooldownStarted = saturatingAdd(cooldownStarted, held);
            if (refundUntil > cooldownPausedAt) refundUntil = saturatingAdd(refundUntil, held);
            cooldownPausedAt = Long.MAX_VALUE;
        }
    }

    private long cooldownTick(long now) { return Math.min(now, cooldownPausedAt); }

    void replaceCooldown(long now, int ticks, boolean refundable) {
        replaceCooldown(now, ticks, refundable ? ticks : 0);
    }

    void replaceCooldown(long now, int ticks, int refundTicks) {
        state = State.COOLDOWN;
        cooldownStarted = cooldownTick(now);
        cooldownDuration = ticks;
        refundUntil = refundTicks > 0 ? saturatingAdd(cooldownStarted, Math.min(ticks, refundTicks)) : Long.MIN_VALUE;
        expire(now);
    }

    boolean lateCost(Activation source,long now,int ticks) {
        if (source==null || source!=ended || state!=State.COOLDOWN || source.cooldownReset || ticks<=source.cost || now<endedAt) return false;
        source.cost=ticks;
        return extendCooldown(now,(int)Math.max(0,ticks-(now-endedAt)));
    }

    boolean beginRatedTimeStop(long now) {
        if (!advance(now) || state == State.ACTIVE || state == State.ACTIVATING) return false;
        beginTimeStopEffect(true);
        return true;
    }

    boolean beginCounterEffect(long now) {
        if (!advance(now) || state != State.IDLE) return false;
        beginTimeStopEffect(false);
        return true;
    }

    private void beginTimeStopEffect(boolean rated) {
        nextActivationId = nextActivationId == Long.MAX_VALUE ? 1 : nextActivationId + 1;
        active = new Activation(nextActivationId, lastToken, ParryOutcome.TIME_STOP);
        active.ratedTimeStop = rated;
        active.derivedStarted = !rated;
        state = State.ACTIVE;
    }

    void handOffEffect(long now) {
        if (!observe(now)) return;
        active = null;
        pending = null;
        replaceCooldown(now, 0, false);
    }

    /** An executed attack can extend the shared gate while a previous effect or window is still active. */
    boolean extendCooldown(long now, int ticks) {
        if (!advance(now) || ticks <= cooldownRemaining(now)) return false;
        cooldownStarted = cooldownTick(now);
        cooldownDuration = ticks;
        if (state == State.IDLE) state = State.COOLDOWN;
        return true;
    }

    /** Advance without input/damage. Delayed updates do not move the failure cooldown into the future. */
    public boolean advance(long now) {
        if (!observe(now)) return false;
        expire(now);
        return true;
    }

    private void expire(long now) {
        if (state == State.WINDOW && elapsed(now, windowStarted) > windowLast)
            beginCooldown(saturatingAdd(windowStarted, (long) windowLast + 1), failureCooldown);
        if (state == State.COOLDOWN && elapsed(cooldownTick(now), cooldownStarted) >= cooldownDuration) {
            long available = cooldownDuration == 0 ? now : saturatingAdd(cooldownStarted, cooldownDuration);
            availableFrom = Math.max(availableFrom, available);
            state = State.IDLE;
            cooldownDuration = 0;
            refundUntil = Long.MIN_VALUE;
        }
    }
    private void beginCooldown(long now, int ticks) {
        state = State.COOLDOWN;
        if (ticks >= cooldownRemaining(now)) {
            cooldownStarted = cooldownTick(now);
            cooldownDuration = ticks;
            refundUntil = Long.MIN_VALUE;
        }
    }
    private boolean observe(long now) {
        if (observed && now < observedTick) return false;
        observed = true; observedTick = now;
        return true;
    }
    private static long elapsed(long now, long start) {
        if (now < start) return 0;
        try { return Math.subtractExact(now, start); }
        catch (ArithmeticException overflow) { return Long.MAX_VALUE; }
    }
    private static long saturatingAdd(long start, long ticks) {
        try { return Math.addExact(start, ticks); }
        catch (ArithmeticException overflow) { return Long.MAX_VALUE; }
    }

    public State state() { return state; }
    public ParryOutcome activeOutcome() { return active == null ? null : active.outcome; }
    public long lastToken() { return lastToken; }
    long windowRemaining(long token, long now) {
        return state == State.WINDOW && token == windowToken && now >= windowStarted
                ? Math.max(0, (long) windowLast + 1 - elapsed(now, windowStarted)) : 0;
    }

    public int windowElapsed(long now) {
        return state == State.WINDOW || state == State.ACTIVATING
                ? (int) Math.min(Integer.MAX_VALUE, elapsed(now, windowStarted)) : -1;
    }
    public int cooldownRemaining(long now) {
        return (int) Math.max(0L, cooldownDuration - Math.min(Integer.MAX_VALUE, elapsed(cooldownTick(now), cooldownStarted)));
    }

    /** A confirmed perfect dodge only clears the shared gate already in force. */
    public boolean clearCooldown(long now) {
        if (!advance(now) || state != State.COOLDOWN) return false;
        ended=null;
        availableFrom = Math.max(availableFrom, now);
        state = State.IDLE;
        cooldownDuration = 0;
        refundUntil = Long.MIN_VALUE;
        return true;
    }

    void resetCooldown(long now) {
        if (!advance(now)) return;
        if (state == State.COOLDOWN) {
            clearCooldown(now);
            return;
        }
        cooldownDuration = 0;
        refundUntil = Long.MIN_VALUE;
        if (active != null) {
            active.cooldownReset = true;
            active.killCredit = 0;
            active.playerKill = false;
        }
    }

    public void clear() {
        state = observed && cooldownRemaining(observedTick) > 0 ? State.COOLDOWN : State.IDLE;
        active = null;
        pending = null;
        windowStarted = 0;
        windowToken = 0;
        if (observed) availableFrom = Math.max(availableFrom, observedTick);
    }
}
