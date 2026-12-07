package dev.combatprototype.gametest;

/** Test scenarios only. No damage, timing, reach or gameplay configuration is defined here. */
public enum InputValidationCase {
    WARDEN_PUNCH(false, true, false, false),
    GOLEM_PUNCH(false, true, false, false),
    WARDEN_SLASH(true, true, false, false),
    GOLEM_SLASH(true, true, false, false),
    WARDEN_PUNCH_KEY(false, true, false, true),
    GOLEM_SLASH_KEY(true, true, false, true),
    WARDEN_SHORT_KEY(false, false, false, true),
    GOLEM_SHORT_SWORD_KEY(true, false, false, true),
    WARDEN_SCREEN_CANCEL(false, false, false, false),
    WARDEN_GRAB_KEY(false, false, true, true),
    GOLEM_GRAB_KEY(false, false, true, true),
    WARDEN_GRAB_TURN_KEY(false, false, true, true),
    WARDEN_BUFFER_CANCEL_KEY(false, false, true, true),
    WARDEN_BUFFER_CANCEL_WITHOUT_ACK(false, false, true, true),
    WARDEN_FINISHER_STOP_KEY(true, false, false, true),
    WARDEN_FINISHER_PHASE_KEY(true, false, false, true),
    WARDEN_MICRO_MOVE_KEY(false, false, false, true),
    WARDEN_MICRO_IDLE_KEY(false, false, false, true),
    WARDEN_MICRO_CHARGE_KEY(false, false, false, true),
    CROSSBOW_LOCK_KEY(false, true, false, true),
    CROSSBOW_NO_LOCK_KEY(false, false, false, true),
    CROSSBOW_SCREEN_CANCEL_KEY(false, false, false, true),
    CROSSBOW_SNEAK_MINING_KEY(false, false, false, true),
    CROSSBOW_NATIVE_USE_KEY(false, false, false, true),
    CROSSBOW_RIGHT_INTERRUPT_KEY(false, false, false, true),
    CROSSBOW_SNEAK_INTERRUPT_MINING_KEY(false, false, false, true),
    GOLEM_NATIVE_SHORT_KEY(false, false, false, true);

    public final boolean sword, full, grab, rebind;
    InputValidationCase(boolean sword, boolean full, boolean grab, boolean rebind) {
        this.sword = sword; this.full = full; this.grab = grab; this.rebind = rebind;
    }
    public boolean golem() { return name().startsWith("GOLEM"); }
    public boolean turn() { return this == WARDEN_GRAB_TURN_KEY; }
    public boolean cancel() { return this == WARDEN_SCREEN_CANCEL || this == WARDEN_BUFFER_CANCEL_KEY || delayedAck(); }
    public boolean delayedAck() { return this == WARDEN_BUFFER_CANCEL_WITHOUT_ACK; }
    public boolean nativeInput() { return this == GOLEM_NATIVE_SHORT_KEY; }
    public boolean finisher(){return this==WARDEN_FINISHER_STOP_KEY||this==WARDEN_FINISHER_PHASE_KEY;}
    public boolean finisherPhase(){return this==WARDEN_FINISHER_PHASE_KEY;}
    public boolean micro(){return this==WARDEN_MICRO_MOVE_KEY||this==WARDEN_MICRO_IDLE_KEY||this==WARDEN_MICRO_CHARGE_KEY;}
    public boolean microIdle(){return this==WARDEN_MICRO_IDLE_KEY;}
    public boolean microCharge(){return this==WARDEN_MICRO_CHARGE_KEY;}
    public boolean crossbow(){return name().startsWith("CROSSBOW_");}
    public boolean crossbowMining(){return this==CROSSBOW_SNEAK_MINING_KEY||crossbowSneakInterrupt();}
    public boolean crossbowSneakInterrupt(){return this==CROSSBOW_SNEAK_INTERRUPT_MINING_KEY;}
    public boolean crossbowNativeUse(){return this==CROSSBOW_NATIVE_USE_KEY;}
    public boolean crossbowRightInterrupt(){return this==CROSSBOW_RIGHT_INTERRUPT_KEY;}
    public boolean crossbowScreenCancel(){return this==CROSSBOW_SCREEN_CANCEL_KEY;}
}
