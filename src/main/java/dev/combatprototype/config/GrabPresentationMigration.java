package dev.combatprototype.config;

import com.electronwill.nightconfig.core.Config;

/** The user's explicit 2026-11-05 grab revision, applied once per server config, leaving other skills alone. */
public final class GrabPresentationMigration {
    public static boolean migrate(Config config) {
        Number revision = config.getOrElse("timeStopGrab.presentationRevision", 0);
        if (revision.intValue() >= 1) return false;
        config.set("timeStopGrab.rangeBlocks", 5.0);
        config.set("timeStopGrab.punchCount", 3);
        config.set("timeStopGrab.punchDamage", 10.0);
        config.set("timeStopGrab.punchIntervalTicks", 18);
        config.set("timeStopGrab.firstHitDelayTicks", 14);
        config.set("timeStopGrab.windupTicks", 6);
        config.set("timeStopGrab.pullTicks", 8);
        config.set("timeStopGrab.presentationRevision", 1);
        return true;
    }
    private GrabPresentationMigration() {}
}
