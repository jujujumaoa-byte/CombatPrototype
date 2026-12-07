package dev.combatprototype.playerrage;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Optional;

/**
 * Per-player, server-thread ledger. All inputs use the same nondecreasing server tick.
 * The caller qualifies hostile sources, attributable displacement, and committed failures.
 * An incoming attack shares one cause ID across its damage settlement and knockback samples.
 * Each independent failed commitment has its own cause ID. Hit and dodge callbacks arrive deduplicated.
 * Causes expire after 15 seconds without a new confirmation. Only the first confirmation dates D2.
 * Unavailability clears rage and pending candidates while still tracking qualified inputs.
 */
public final class PlayerRageLedger {
    public static final int MAX_RAGE = 200;

    private static final int TICKS_PER_SECOND = 20;
    private static final int GRACE_TICKS = 4 * TICKS_PER_SECOND;
    private static final int ACTIVITY_TICKS = 8 * TICKS_PER_SECOND;
    private static final int RECOVERY_TICKS = 10 * TICKS_PER_SECOND;
    private static final int D1_TICKS = 5 * TICKS_PER_SECOND;
    private static final int D2_NO_HIT_TICKS = 8 * TICKS_PER_SECOND;
    private static final int D3_TICKS = 10 * TICKS_PER_SECOND;
    private static final int FRUSTRATION_TICKS = 15 * TICKS_PER_SECOND;
    private static final long NO_TICK = -1;

    // All rewards, the 35% supplement, and tick decay are exactly representable at this scale.
    private static final int UNITS_PER_POINT = 1600;
    private static final int FULL = MAX_RAGE * UNITS_PER_POINT;
    private static final int REJECTED_FULL = 160 * UNITS_PER_POINT;
    private static final int DECAY_PER_TICK = 3 * UNITS_PER_POINT / TICKS_PER_SECOND;

    /** Health is the post-settlement snapshot. Availability covers cooldown and active burst. */
    public record Context(double health, double maxHealth, boolean legalCombat, boolean available) {}

    public enum AttackKind {
        NORMAL(5), SPRINT(8), CHARGED(12), ADVANCED(18);

        private final int base;

        AttackKind(int base) {
            this.base = base;
        }
    }

    /** Snapshot of the crossing. A lethal candidate belongs to this exact damage cause. */
    public record Candidate(long tick, long causeId, boolean lethal, boolean d1, boolean d2, boolean d3) {}

    private static final class Repetition {
        private int rank;
        private long lastTick;

        int confirm(long tick) {
            int quarters = quartersAt(tick);
            rank = Math.min(4, 5 - quarters);
            lastTick = tick;
            return quarters;
        }

        int quartersAt(long tick) {
            return 4 - rank + (int) Math.min(rank, (tick - lastTick) / RECOVERY_TICKS);
        }
    }

    private static final class Cause {
        private final long firstTick;
        private long latestTick;
        private boolean failure;
        private long directLossTick = NO_TICK;
        private long landingLossTick = NO_TICK;
        private double directHealthLost;
        private double landingHealthLost;
        private double totalLost;
        private int damageUnits;
        private int damageQuarters;
        private int knockbackBase;
        private int knockbackQuarters;
        private boolean emergencySuppressed;

        Cause(long tick) {
            firstTick = tick;
        }

        int compoundUnits() {
            int knockbackUnits = rewardUnits(knockbackBase, 100, knockbackQuarters);
            return PlayerRageLedger.compoundUnits(damageUnits, knockbackUnits);
        }
    }

    private final LinkedHashMap<Long, Cause> causes = new LinkedHashMap<>();
    private final Repetition damageRepetition = new Repetition();
    private final Repetition knockbackRepetition = new Repetition();
    private final Repetition failureRepetition = new Repetition();
    private final Deque<Long> hits = new ArrayDeque<>(3);
    private final Deque<Long> dodges = new ArrayDeque<>(2);
    private long currentTick;
    private long lastPositiveTick;
    private int rageUnits;
    private Candidate pending;

    public void advance(long tick, Context context) {
        if (tick < currentTick) {
            throw new IllegalArgumentException("Player rage requires nondecreasing server ticks");
        }

        if (!context.available()) {
            rageUnits = 0;
            pending = null;
        } else if (tick > currentTick) {
            cancelCandidate();
            decayTo(tick);
        }
        currentTick = tick;

        var oldest = causes.firstEntry();
        while (oldest != null && tick - oldest.getValue().latestTick > FRUSTRATION_TICKS) {
            causes.pollFirstEntry();
            oldest = causes.firstEntry();
        }
    }

    /** One authoritative settlement per cause. Lethal marks the confirmed would-be-death path. */
    public void damage(long tick, long causeId, double healthLost, double absorptionLost,
                       boolean lethal, Context context) {
        confirmDamage(tick, causeId, healthLost, absorptionLost, lethal, context, false, false);
    }

    /** A verified landing can increase the same cause's damage entitlement without starting another frustration. */
    public void landingDamage(long tick, long causeId, double healthLost, double absorptionLost,
                              boolean lethal, Context context) {
        confirmDamage(tick, causeId, healthLost, absorptionLost, lethal, context, true, false);
    }

    void rescuedDamage(long tick, long causeId, double healthLost, double absorptionLost, Context context, boolean landing) {
        confirmDamage(tick, causeId, healthLost, absorptionLost, false, context, landing, true);
    }

    boolean qualifiesLethal(long tick, long causeId, double healthLost, double absorptionLost, Context context) {
        if (tick < currentTick || !context.available() || !context.legalCombat() || !validHealth(context)
                || !validLoss(healthLost) || healthLost <= 0 || !validLoss(absorptionLost)
                || !Double.isFinite(healthLost + absorptionLost) || pending != null && pending.lethal() && tick == currentTick)
            return false;
        Cause cause = causes.get(causeId);
        if (cause != null && (cause.failure || cause.directLossTick != NO_TICK || cause.landingLossTick != NO_TICK
                || cause.emergencySuppressed)) return false;
        int damageUnits = rewardUnits(65, 160, damageRepetition.quartersAt(tick));
        int knockbackUnits = cause == null ? 0 : rewardUnits(cause.knockbackBase, 100, cause.knockbackQuarters);
        int gain = compoundUnits(damageUnits, knockbackUnits) - knockbackUnits;
        int balance = decayedRage(tick, pending == null || tick == currentTick ? rageUnits : REJECTED_FULL);
        return gain > 0 && balance + gain >= FULL;
    }

    private void confirmDamage(long tick, long causeId, double healthLost, double absorptionLost,
                               boolean lethal, Context context, boolean landing, boolean suppressEmergency) {
        advance(tick, context);
        if (!context.legalCombat() || !validHealth(context)
                || !validLoss(healthLost) || !validLoss(absorptionLost)) return;
        double totalLost = healthLost + absorptionLost;
        if (!Double.isFinite(totalLost) || totalLost <= 0) return;

        Cause cause = causes.get(causeId);
        if (cause != null && (cause.failure || cause.landingLossTick != NO_TICK
                || !landing && cause.directLossTick != NO_TICK)) return;
        if (cause == null) cause = new Cause(tick);
        cause.emergencySuppressed |= suppressEmergency;
        int before = cause.compoundUnits();
        if (cause.directLossTick == NO_TICK) cause.damageQuarters = damageRepetition.confirm(tick);
        if (landing) {
            cause.landingLossTick = tick;
            cause.landingHealthLost = healthLost;
        } else {
            cause.directLossTick = tick;
            cause.directHealthLost = healthLost;
        }
        cause.totalLost += totalLost;
        int base = lethal ? 65 : damageBase(cause.totalLost / context.maxHealth());
        int percent = lethal ? 160 : healthMultiplier(context.health() / context.maxHealth());
        cause.damageUnits = Math.max(cause.damageUnits, rewardUnits(base, percent, cause.damageQuarters));
        remember(causeId, cause);
        gain(causeId, cause.compoundUnits() - before, lethal, context, cause.emergencySuppressed);
    }

    /** Distance is the absolute cumulative attributable displacement for this cause. */
    public void knockback(long tick, long causeId, double distance, Context context) {
        advance(tick, context);
        if (!context.legalCombat() || !Double.isFinite(distance)) return;
        int base = knockbackBase(distance);
        if (base == 0) return;

        Cause cause = causes.get(causeId);
        if (cause != null && (cause.failure || base <= cause.knockbackBase)) return;
        if (cause == null) cause = new Cause(tick);
        int before = cause.compoundUnits();
        if (cause.knockbackBase == 0) {
            cause.knockbackQuarters = knockbackRepetition.confirm(tick);
        }
        cause.knockbackBase = base;
        remember(causeId, cause);
        gain(causeId, cause.compoundUnits() - before, false, context, cause.emergencySuppressed);
    }

    public void failure(long tick, long causeId, AttackKind kind, boolean fullyBlocked, Context context) {
        advance(tick, context);
        if (!context.legalCombat() || causes.containsKey(causeId)) return;
        int units = rewardUnits(kind.base, fullyBlocked ? 50 : 100, failureRepetition.confirm(tick));
        Cause cause = new Cause(tick);
        cause.failure = true;
        remember(causeId, cause);
        gain(causeId, units, false, context, false);
    }

    public void hit(long tick, Context context) {
        advance(tick, context);
        if (context.legalCombat()) recordActivity(hits, 3);
    }

    public void dodge(long tick, Context context) {
        advance(tick, context);
        if (context.legalCombat()) recordActivity(dodges, 2);
    }

    public double rage() {
        return rageUnits / (double) UNITS_PER_POINT;
    }

    /**
     * Consume the same-tick handoff once and spend its full rage.
     * An unclaimed candidate expires to 160 when the clock advances.
     */
    public Optional<Candidate> takeCandidate() {
        if (pending == null) return Optional.empty();
        Candidate candidate = pending;
        pending = null;
        rageUnits = 0;
        return Optional.of(candidate);
    }

    /** A zero lethal cause requests a nonlethal candidate. A mismatch leaves the handoff pending. */
    Optional<Candidate> takeCandidate(long tick, long lethalCause) {
        if (pending == null || pending.tick() != tick) return Optional.empty();
        boolean matches = lethalCause == 0 ? !pending.lethal()
                : pending.lethal() && pending.causeId() == lethalCause;
        return matches ? takeCandidate() : Optional.empty();
    }

    Candidate pending() { return pending; }

    void spend() {
        pending = null;
        rageUnits = 0;
    }

    void cancelCandidate() {
        if (pending == null) return;
        pending = null;
        rageUnits = REJECTED_FULL;
    }

    private void remember(long causeId, Cause cause) {
        cause.latestTick = currentTick;
        causes.putLast(causeId, cause);
    }

    private void gain(long causeId, int units, boolean lethal, Context context, boolean suppressEmergency) {
        if (units <= 0 || !context.available() || pending != null) return;
        lastPositiveTick = currentTick;
        rageUnits = Math.min(FULL, rageUnits + units);
        if (rageUnits != FULL) return;

        Candidate candidate = evaluate(causeId, lethal, context);
        if (!suppressEmergency && (candidate.lethal() || candidate.d1() || candidate.d2() || candidate.d3())) {
            pending = candidate;
        } else {
            rageUnits = REJECTED_FULL;
        }
    }

    private Candidate evaluate(long causeId, boolean lethal, Context context) {
        int frustrations = 0;
        boolean recentLoss = false;
        double healthLost = 0;
        int recentIndependentFrustrations = 0;
        for (Cause cause : causes.values()) {
            if (within(cause.firstTick, FRUSTRATION_TICKS)) frustrations++;
            if (within(cause.directLossTick, D1_TICKS) || within(cause.landingLossTick, D1_TICKS)) recentLoss = true;
            boolean recentDirectLoss = within(cause.directLossTick, D3_TICKS);
            boolean recentLandingLoss = within(cause.landingLossTick, D3_TICKS);
            if (recentDirectLoss) healthLost += cause.directHealthLost;
            if (recentLandingLoss) healthLost += cause.landingHealthLost;
            if (recentDirectLoss || recentLandingLoss || within(cause.firstTick, D3_TICKS)) recentIndependentFrustrations++;
        }
        double healthFraction = validHealth(context) ? context.health() / context.maxHealth() : Double.NaN;
        Long lastHit = hits.peekLast();
        boolean d1 = healthFraction <= 0.15 && recentLoss;
        boolean d2 = frustrations >= 5 && (lastHit == null || currentTick - lastHit >= D2_NO_HIT_TICKS);
        boolean d3 = healthFraction <= 0.50 && healthLost >= context.maxHealth() * 0.60
                && recentIndependentFrustrations >= 2;
        return new Candidate(currentTick, causeId, lethal, d1, d2, d3);
    }

    private boolean within(long eventTick, int window) {
        return eventTick != NO_TICK && currentTick - eventTick <= window;
    }

    private void recordActivity(Deque<Long> activity, int limit) {
        if (activity.size() == limit) activity.removeFirst();
        activity.addLast(currentTick);
    }

    private void decayTo(long tick) {
        rageUnits = decayedRage(tick, rageUnits);
    }

    private int decayedRage(long tick, int balance) {
        if (balance == 0 || tick == currentTick) return balance;
        long graceRemaining = Math.max(0, GRACE_TICKS - (currentTick - lastPositiveTick));
        long decayStart = currentTick + Math.min(tick - currentTick, graceRemaining);
        long decayTicks = tick - decayStart;
        long thirdHit = hits.size() == 3 ? hits.getFirst() : NO_TICK;
        long secondDodge = dodges.size() == 2 ? dodges.getFirst() : NO_TICK;
        long streakStart = Math.max(thirdHit, secondDodge);
        long fastTicks = streakStart == NO_TICK ? 0
                : Math.min(decayTicks, Math.max(0, ACTIVITY_TICKS - (decayStart - streakStart)));
        long cappedTicks = Math.min(decayTicks, (FULL + DECAY_PER_TICK - 1) / DECAY_PER_TICK);
        return balance - (int) Math.min(balance, (cappedTicks + fastTicks) * DECAY_PER_TICK);
    }

    private static int compoundUnits(int damageUnits, int knockbackUnits) {
        return Math.max(damageUnits, knockbackUnits) + 35 * Math.min(damageUnits, knockbackUnits) / 100;
    }

    private static boolean validHealth(Context context) {
        return Double.isFinite(context.health()) && Double.isFinite(context.maxHealth()) && context.maxHealth() > 0;
    }

    private static boolean validLoss(double value) {
        return Double.isFinite(value) && value >= 0;
    }

    private static int rewardUnits(int base, int percent, int quarters) {
        return base * percent * quarters * (UNITS_PER_POINT / (100 * 4));
    }

    private static int damageBase(double fraction) {
        if (fraction > 0.30) return 55;
        if (fraction > 0.15) return 35;
        if (fraction > 0.05) return 20;
        if (fraction >= 0.01) return 8;
        return 2;
    }

    private static int healthMultiplier(double fraction) {
        if (fraction > 0.60) return 100;
        if (fraction >= 0.35) return 125;
        if (fraction >= 0.15) return 160;
        return 200;
    }

    private static int knockbackBase(double distance) {
        if (distance > 4) return 25;
        if (distance > 2) return 20;
        if (distance > 1) return 14;
        if (distance >= 0.25) return 8;
        return 0;
    }
}
