package dev.combatprototype.ability;

import dev.combatprototype.rating.RatingRank.Permission;

/** Canonical costs and rating permissions for ordinary advanced abilities. */
public enum Ability {
    PERFECT_PHASE(600, Permission.PERFECT_PHASE),
    PHASE_JAB(250, Permission.SMALL_DERIVATION, PERFECT_PHASE),
    SMALL_SUSANOO(450, Permission.SMALL_DERIVATION, PERFECT_PHASE),
    SMALL_SWORD_DANCE(500, Permission.SMALL_DERIVATION, PERFECT_PHASE),
    VOID_DOMAIN(750, Permission.SMALL_DERIVATION, PERFECT_PHASE),
    TIME_STOP(900, Permission.TIME_STOP),
    TRIPLE_GRAB(500, Permission.LARGE_DERIVATION, TIME_STOP),
    LARGE_SWORD_DANCE(700, Permission.LARGE_DERIVATION, TIME_STOP),
    LARGE_SUSANOO(750, Permission.LARGE_DERIVATION, TIME_STOP),
    GARDEN_DOMAIN(1000, Permission.LARGE_DERIVATION, TIME_STOP),
    BODYSLAM(1500, Permission.BODYSLAM, TIME_STOP),
    DIMENSION_CUT(1500, Permission.DIMENSION_CUT, TIME_STOP);

    private final int cost;
    private final Permission permission;
    private final Ability source;

    Ability(int cost, Permission permission) {
        this(cost, permission, null);
    }

    Ability(int cost, Permission permission, Ability source) {
        this.cost = cost;
        this.permission = permission;
        this.source = source;
    }

    public int cost() { return cost; }
    public Permission permission() { return permission; }
    public boolean derivesFrom(Ability ability) { return source != null && source == ability; }
}
