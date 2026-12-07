package dev.combatprototype.rating;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;

import static dev.combatprototype.rating.RatingRules.*;

public final class RatingLedger {
    public enum Outcome {
        PENDING, ACCEPTED, DUPLICATE_OR_STALE, NO_OPEN_ATTACK, INELIGIBLE, NO_EFFECTIVE_CONTACT,
        NO_HOSTILE_HEALTH_LOSS, DAMAGE_WINDOW_COVERED, ADVANCED_TRANSACTION, ALREADY_REDEEMED,
        GRACE, PAUSED, AT_LIMIT, DECAY, CLEARED
    }

    public record Change(Outcome outcome, int deltaUnits, int balanceUnits) {
        public double delta() { return (double) deltaUnits / UNITS_PER_POINT; }
        public double balance() { return (double) balanceUnits / UNITS_PER_POINT; }
    }

    private record Contact(UUID target, int phase) {}
    private static final class Attack {
        final Move move;
        final double base;
        final boolean boosted, advanced;
        final HashSet<Contact> contacts = new HashSet<>();
        final HashSet<UUID> targets = new HashSet<>();
        boolean stepReinforcementCredited;

        Attack(Move move, double base, boolean boosted, boolean advanced) {
            this.move = move;
            this.base = base;
            this.boosted = boosted;
            this.advanced = advanced;
        }
    }

    private static final int MAX_UNITS = MAX_SCORE * UNITS_PER_POINT;
    private static final int DODGE_NORMAL_UNITS_PER_TICK = 60;
    private static final int DODGE_EXTREME_UNITS_PER_TICK = 75;
    private final ArrayDeque<Move> history = new ArrayDeque<>();
    private final Map<Long, Attack> openAttacks = new HashMap<>();
    private final RatingProgression progression;
    private final DodgeInterval interval = new DodgeInterval();
    private int scoreUnits, combo, windowPenalty;
    private int redeemedDodgeTicks;
    private boolean redeemedDodgeExtreme;
    private long attackSequence, damageSequence, defenseSequence, dodgeSequence;
    private long lastBehavior = -1, lastDecayTick = -1, lastRedemption = -1, windowStart = -1;

    public RatingLedger() { this(0); }

    public RatingLedger(int initialScore) {
        if (initialScore < 0 || initialScore > MAX_SCORE) throw new IllegalArgumentException("Invalid initial score");
        progression = null;
        scoreUnits = initialScore * UNITS_PER_POINT;
        if (initialScore > 0) lastBehavior = 0;
    }

    RatingLedger(RatingProgression progression) { this.progression = progression; }

    public double score() { return (double) balanceUnits() / UNITS_PER_POINT; }

    DodgeInterval interval() { return interval; }

    public Change beginAttack(long sequence, Move move, double base, boolean boosted, boolean advanced) {
        if (sequence <= attackSequence) return unchanged(Outcome.DUPLICATE_OR_STALE);
        attackSequence = sequence;
        if (move == null || !Double.isFinite(base) || (move == Move.CHARGED_FIST
                ? base < Move.NEUTRAL_FIST.base || base > move.base : base != move.base)) return unchanged(Outcome.INELIGIBLE);
        openAttacks.put(sequence, new Attack(move, base, boosted, advanced));
        return unchanged(Outcome.PENDING);
    }

    public Change contact(long tick, long attackId, UUID target, int phase, boolean effective, boolean advanced) {
        if (stale(tick)) return unchanged(Outcome.DUPLICATE_OR_STALE);
        Attack attack = openAttacks.get(attackId);
        if (attack == null) return unchanged(Outcome.NO_OPEN_ATTACK);
        if (target == null || phase < 0) return unchanged(Outcome.INELIGIBLE);
        if (!attack.contacts.add(new Contact(target, phase))) return unchanged(Outcome.DUPLICATE_OR_STALE);
        if (attack.advanced || advanced) return unchanged(Outcome.ADVANCED_TRANSACTION);
        if (!effective) return unchanged(Outcome.NO_EFFECTIVE_CONTACT);
        attack.targets.add(target);
        markBehavior(tick);
        return unchanged(Outcome.PENDING);
    }

    boolean canReinforce(long attackId) {
        Attack attack = openAttacks.get(attackId);
        return attack != null && !attack.advanced && !attack.stepReinforcementCredited;
    }

    Change creditStepReinforcement(long tick, long attackId) {
        if (stale(tick)) return unchanged(Outcome.DUPLICATE_OR_STALE);
        Attack attack = openAttacks.get(attackId);
        if (attack == null) return unchanged(Outcome.NO_OPEN_ATTACK);
        if (attack.stepReinforcementCredited) return unchanged(Outcome.DUPLICATE_OR_STALE);
        if (attack.advanced || attack.targets.isEmpty()) return unchanged(Outcome.INELIGIBLE);
        attack.stepReinforcementCredited = true;
        return change(tick, Outcome.ACCEPTED, 50 * UNITS_PER_POINT);
    }

    public Change finishAttack(long attackId) {
        if (progression != null) throw new IllegalStateException("Live attack settlement requires the server tick");
        return finishAttack(lastDecayTick, attackId);
    }

    Change finishAttack(long tick, long attackId) {
        if (stale(tick)) return unchanged(Outcome.DUPLICATE_OR_STALE);
        Attack attack = openAttacks.remove(attackId);
        if (attack == null) return unchanged(Outcome.NO_OPEN_ATTACK);
        if (attack.advanced || progression != null && progression.abilityLocked()) return unchanged(Outcome.ADVANCED_TRANSACTION);
        if (attack.targets.isEmpty()) return unchanged(Outcome.NO_EFFECTIVE_CONTACT);
        if (combo < 30) combo++;
        int repeats = 0;
        for (Move move : history) if (move == attack.move) repeats++;
        Move previous = history.peekLast();
        int gain = attackGain(attack.base, repeats, previous != null && previous != attack.move,
                attack.targets.size(), combo, attack.boosted);
        if (history.size() == HISTORY_SIZE) history.removeFirst();
        history.addLast(attack.move);
        return change(tick, Outcome.ACCEPTED, gain * UNITS_PER_POINT);
    }

    public Change damage(long tick, long sequence, boolean hostile, double healthLost, double maxHealth) {
        if (stale(tick) || sequence <= damageSequence) return unchanged(Outcome.DUPLICATE_OR_STALE);
        damageSequence = sequence;
        int tier = hostile ? damagePenalty(healthLost, maxHealth) : 0;
        if (tier == 0) return unchanged(Outcome.NO_HOSTILE_HEALTH_LOSS);
        combo = 0;
        boolean windowOpen = windowStart >= 0 && tick - windowStart < DAMAGE_WINDOW_TICKS;
        if (!windowOpen && balanceUnits() == 0) return unchanged(Outcome.AT_LIMIT);
        int previous = windowOpen ? windowPenalty : 0;
        if (tier <= previous) return unchanged(Outcome.DAMAGE_WINDOW_COVERED);
        if (!windowOpen) windowStart = tick;
        windowPenalty = tier;
        int delta = -(tier - previous) * UNITS_PER_POINT;
        if (progression != null && progression.recordAbilityHurt(tick, delta)) return unchanged(Outcome.ACCEPTED);
        return change(tick, Outcome.ACCEPTED, delta);
    }

    public Change defense(long tick, long sequence, boolean basicParry, boolean ratingTransition) {
        return defense(tick, sequence, basicParry, ratingTransition, false);
    }

    Change authorizedBasicParry(long tick, long sequence) {
        return defense(tick, sequence, true, false, true);
    }

    private Change defense(long tick, long sequence, boolean basicParry, boolean ratingTransition, boolean qualifiedAtStart) {
        if (stale(tick) || sequence <= defenseSequence) return unchanged(Outcome.DUPLICATE_OR_STALE);
        defenseSequence = sequence;
        int balance = balanceUnits();
        boolean canBasicParry = progression == null ? ratingTransition || balance < 500 * UNITS_PER_POINT
                : progression.permits(RatingRank.Permission.BASIC_PARRY);
        if (basicParry && !qualifiedAtStart && !canBasicParry) return unchanged(Outcome.INELIGIBLE);
        markBehavior(tick);
        if (!basicParry) return unchanged(Outcome.ACCEPTED);
        interval.parry(tick);
        int result = Math.min(650 * UNITS_PER_POINT, Math.max(500 * UNITS_PER_POINT, balance + 150 * UNITS_PER_POINT));
        return change(tick, Outcome.ACCEPTED, Math.max(0, result - balance));
    }

    public Change redeemDodge(long tick, long sequence, int eligibleTicks, boolean extreme, boolean advanced) {
        if (stale(tick) || tick < lastRedemption || sequence <= dodgeSequence) return unchanged(Outcome.DUPLICATE_OR_STALE);
        dodgeSequence = sequence;
        if (advanced) return unchanged(Outcome.ADVANCED_TRANSACTION);
        if (eligibleTicks < 0 || eligibleTicks > DodgeInterval.CAP_TICKS) return unchanged(Outcome.INELIGIBLE);
        if (lastRedemption == tick) {
            if (!extreme || redeemedDodgeExtreme || redeemedDodgeTicks == 0) return unchanged(Outcome.ALREADY_REDEEMED);
            redeemedDodgeExtreme = true;
            return change(tick, Outcome.ACCEPTED, redeemedDodgeTicks * (DODGE_EXTREME_UNITS_PER_TICK - DODGE_NORMAL_UNITS_PER_TICK));
        }
        lastRedemption = tick;
        redeemedDodgeTicks = eligibleTicks;
        redeemedDodgeExtreme = extreme;
        markBehavior(tick);
        return creditDodge(tick, eligibleTicks, extreme);
    }

    Change finishCombatTick(long tick, DodgeInterval.Threat threat, boolean bossPaused, Runnable disengage) {
        if (stale(tick)) return unchanged(Outcome.DUPLICATE_OR_STALE);
        var settlement = interval.finishTick(tick, threat, bossPaused);
        if (settlement.disengaged()) disengage.run();
        if (settlement.redeemTicks() < 0) return unchanged(Outcome.PENDING);
        markBehavior(tick);
        return creditDodge(tick, settlement.redeemTicks(), threat == DodgeInterval.Threat.EXTREME_AVOIDANCE);
    }

    private Change creditDodge(long tick, int ticks, boolean extreme) {
        return change(tick, Outcome.ACCEPTED, ticks * (extreme ? DODGE_EXTREME_UNITS_PER_TICK : DODGE_NORMAL_UNITS_PER_TICK));
    }

    public Change endTick(long tick, boolean paused) {
        if (stale(tick) || tick == lastDecayTick) return unchanged(Outcome.DUPLICATE_OR_STALE);
        lastDecayTick = tick;
        if (paused || progression != null && (progression.pausesDecay() || progression.abilitySettledOn(tick))) return unchanged(Outcome.PAUSED);
        int balance = balanceUnits();
        if (balance == 0 || balance == MAX_UNITS) return unchanged(Outcome.AT_LIMIT);
        if (tick - lastBehavior <= GRACE_TICKS) return unchanged(Outcome.GRACE);
        return change(tick, Outcome.DECAY, -2 * decayPerSecond(balance / UNITS_PER_POINT));
    }

    public Change clear() {
        int before = balanceUnits();
        resetActivity();
        interval.clear();
        if (progression != null) progression.clear();
        else scoreUnits = 0;
        return new Change(Outcome.CLEARED, -before, 0);
    }

    void resetActivity() {
        history.clear();
        discardOpenAttacks();
        combo = windowPenalty = 0;
        redeemedDodgeTicks = 0;
        redeemedDodgeExtreme = false;
        lastBehavior = lastRedemption = windowStart = -1;
    }

    void discardOpenAttacks() { openAttacks.clear(); }

    private void markBehavior(long tick) { lastBehavior = Math.max(tick, lastBehavior); }

    private boolean stale(long tick) {
        return tick < lastDecayTick || progression != null && !progression.acceptsTick(tick);
    }

    private int balanceUnits() { return progression == null ? scoreUnits : progression.projectedUnits(); }

    private Change unchanged(Outcome outcome) { return new Change(outcome, 0, balanceUnits()); }

    private Change change(long tick, Outcome outcome, int delta) {
        int before = balanceUnits();
        if (progression != null) progression.record(tick, delta);
        else scoreUnits = Math.clamp(scoreUnits + delta, 0, MAX_UNITS);
        int after = balanceUnits();
        return new Change(outcome, after - before, after);
    }
}
