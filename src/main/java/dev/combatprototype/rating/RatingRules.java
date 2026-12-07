package dev.combatprototype.rating;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class RatingRules {
    public static final int MAX_SCORE = 1500;
    public static final int GRACE_TICKS = 60;
    public static final int DAMAGE_WINDOW_TICKS = 20;
    public static final int HISTORY_SIZE = 6;
    public static final int BOOST_POINTS = 50;
    static final int UNITS_PER_POINT = 40;

    public enum Move {
        NEUTRAL_FIST(25), FORWARD_FIST(35), SIDE_FIST(30), BACK_FIST(20), SPRINT_FIST(45), CHARGED_FIST(60),
        SWORD_SWEEP(30), SWORD_THRUST(35), SWORD_RETREAT(20);

        public final int base;
        Move(int base) { this.base = base; }
    }

    public static int attackGain(double base, int repeats, boolean changed, int targets, int combo, boolean boosted) {
        if (targets <= 0) return 0;
        int variety = repeats >= 3 ? 60 : repeats == 2 ? 85 : 100;
        int link = !changed ? 0 : repeats == 0 ? 15 : repeats == 1 ? 10 : 0;
        int area = switch (targets) { case 1 -> 100; case 2 -> 130; case 3 -> 140; default -> 150; };
        int chain = combo >= 30 ? 120 : combo >= 20 ? 115 : combo >= 10 ? 110 : combo >= 5 ? 105 : 100;
        return BigDecimal.valueOf(base).multiply(BigDecimal.valueOf(variety * area, 4))
                .add(BigDecimal.valueOf(link)).multiply(BigDecimal.valueOf(chain, 2))
                .setScale(0, RoundingMode.HALF_UP).intValueExact() + (boosted ? BOOST_POINTS : 0);
    }

    public static int damagePenalty(double healthLost, double maxHealth) {
        if (!Double.isFinite(healthLost) || !Double.isFinite(maxHealth) || healthLost <= 0 || maxHealth <= 0) return 0;
        double percent = healthLost * 100;
        return percent <= maxHealth * 5 ? 30 : percent <= maxHealth * 15 ? 60 : percent <= maxHealth * 30 ? 100 : 150;
    }

    public static int decayPerSecond(int wholeScore) {
        if (wholeScore >= MAX_SCORE) return 0;
        if (wholeScore >= 1200) return 19;
        if (wholeScore >= 1000) return 15;
        if (wholeScore >= 750) return 11;
        if (wholeScore >= 500) return 8;
        if (wholeScore >= 250) return 5;
        return 3;
    }

    private RatingRules() {}
}
