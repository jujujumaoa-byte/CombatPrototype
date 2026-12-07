package dev.combatprototype.attack;

/** Pure speed-to-duration policy. Collision geometry and launch attribution are checked separately. */
public final class WallImpactRules {
    public static int stunTicks(double impactSpeed, double minSpeed, double fullSpeed, int minTicks, int maxTicks) {
        if (!Double.isFinite(impactSpeed) || !Double.isFinite(minSpeed) || !Double.isFinite(fullSpeed)
                || impactSpeed < Math.max(0.0, minSpeed) || impactSpeed <= 0.0) return 0;
        int low = Math.max(1, Math.min(minTicks, maxTicks));
        int high = Math.max(low, Math.max(minTicks, maxTicks));
        double fraction = fullSpeed <= minSpeed ? 1.0 : Math.clamp((impactSpeed - minSpeed) / (fullSpeed - minSpeed), 0.0, 1.0);
        return low + (int) Math.round((high - (double) low) * fraction);
    }
    private WallImpactRules() {}
}
