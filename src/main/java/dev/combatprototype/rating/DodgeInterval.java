package dev.combatprototype.rating;

final class DodgeInterval {
    static final int CAP_TICKS = 200;
    static final int DISENGAGE_TICKS = 160;

    enum Threat {
        NONE, CREDIBLE, NORMAL_AVOIDANCE, EXTREME_AVOIDANCE;

        boolean avoided() { return this == NORMAL_AVOIDANCE || this == EXTREME_AVOIDANCE; }
    }

    record Settlement(int redeemTicks, boolean disengaged) {
        static final Settlement NONE = new Settlement(-1, false);
    }

    private int storedTicks, preCommitTicks, noThreatTicks;
    private long lastTick = -1, commitTick = -1, parryTick = -1, advancedTick = -1;

    boolean pending(long tick) { return tick > lastTick; }
    boolean advancedOn(long tick) { return tick == advancedTick; }

    void commit(long tick) {
        if (pending(tick) && commitTick != tick) {
            commitTick = tick;
            preCommitTicks = storedTicks;
        }
        storedTicks = 0;
    }

    void parry(long tick) {
        parryTick = tick;
        clearCredit();
    }

    void advanced(long tick) {
        advancedTick = tick;
        clearCredit();
    }

    void clear() {
        clearCredit();
        noThreatTicks = 0;
    }

    Settlement finishTick(long tick, Threat threat, boolean bossPaused) {
        if (!pending(tick)) return Settlement.NONE;
        lastTick = tick;
        if (advancedOn(tick) || bossPaused && threat == Threat.NONE) return Settlement.NONE;
        if (threat == Threat.NONE) {
            if (noThreatTicks < DISENGAGE_TICKS && ++noThreatTicks == DISENGAGE_TICKS) {
                clearCredit();
                return new Settlement(-1, true);
            }
            return Settlement.NONE;
        }
        noThreatTicks = 0;
        if (parryTick == tick) return Settlement.NONE;
        if (commitTick != tick) storedTicks = Math.min(CAP_TICKS, storedTicks + 1);
        if (!threat.avoided()) return Settlement.NONE;
        int redeemTicks = commitTick == tick ? preCommitTicks : storedTicks;
        clearCredit();
        return new Settlement(redeemTicks, false);
    }

    private void clearCredit() { storedTicks = preCommitTicks = 0; }
}
