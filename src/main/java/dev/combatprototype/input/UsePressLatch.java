package dev.combatprototype.input;

/** Ownership is chosen once at the physical down edge and retained until release. */
public final class UsePressLatch {
    public enum Edge { NONE, OWNED_PRESS, VANILLA_PRESS, OWNED_RELEASE }
    private boolean down;
    private boolean owned;

    public Edge update(boolean currentlyDown, boolean canOwnNewPress) {
        if (currentlyDown == down) return Edge.NONE;
        down = currentlyDown;
        if (currentlyDown) {
            owned = canOwnNewPress;
            return owned ? Edge.OWNED_PRESS : Edge.VANILLA_PRESS;
        }
        boolean wasOwned = owned;
        owned = false;
        return wasOwned ? Edge.OWNED_RELEASE : Edge.NONE;
    }

    public boolean ownsPress() { return owned; }
    public boolean isDown() { return down; }

    /** Preserve an already held key as the baseline after losing a connection. */
    public void reset(boolean currentlyDown) { down = currentlyDown; owned = false; }
}
