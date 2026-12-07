package dev.combatprototype.config;

import com.electronwill.nightconfig.core.Config;

/** Apply the handoff's changed defaults once to worlds upgraded from V0.13.0. */
public final class V12BalanceMigration {
    public static boolean migrate(Config config) {
        Number revision = config.getOrElse("v12Revision", 0);
        if (revision.intValue() >= 1) return false;
        config.set("blackFlash.healHealthPoints", 5.0);
        config.set("parry.timeStopSuccessCooldownTicks", 500);
        config.set("parry.phaseSuccessCooldownTicks", 300);
        config.set("parry.dodgeSuccessCooldownTicks", 200);
        config.set("v12Revision", 1);
        return true;
    }

    private V12BalanceMigration() {}
}
