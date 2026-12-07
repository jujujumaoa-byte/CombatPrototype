package dev.combatprototype.defense;

/** A successful real-damage parry selects one effect; the timeline does not implement that effect. */
public enum ParryOutcome {
    TIME_STOP,
    PHASE,
    DODGE
}
