package dev.combatprototype.rating;

public enum RatingRank {
    NONE, D, C, B, A, S, SS, SSS;

    public enum Permission {
        BASIC_PARRY, STEP, ENHANCED_COUNTER, PERFECT_PHASE, SMALL_DERIVATION,
        TIME_STOP, LARGE_DERIVATION, DIMENSION_CUT, BODYSLAM
    }

    public static RatingRank fromScore(int wholeScore) {
        if (wholeScore >= RatingRules.MAX_SCORE) return SSS;
        if (wholeScore >= 1200) return SS;
        if (wholeScore >= 1000) return S;
        if (wholeScore >= 750) return A;
        if (wholeScore >= 500) return B;
        if (wholeScore >= 250) return C;
        if (wholeScore >= 100) return D;
        return NONE;
    }

    public boolean permits(Permission permission) {
        return switch (permission) {
            case BASIC_PARRY -> this == NONE || this == D || this == C;
            case STEP, ENHANCED_COUNTER -> this == B;
            case PERFECT_PHASE, SMALL_DERIVATION -> this == A;
            case TIME_STOP, LARGE_DERIVATION -> this == S || this == SS || this == SSS;
            case DIMENSION_CUT, BODYSLAM -> this == SSS;
        };
    }
}
