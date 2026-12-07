package dev.combatprototype.visuals.client;

/** Grab tracks are authored on the physical side used by each server punch. */
public final class GrabArmBinding {
    public static boolean mirrored(String animation) { return false; }
    public static String sourceBone(String physicalBone,String animation) { return physicalBone; }
    private GrabArmBinding() {}
}
