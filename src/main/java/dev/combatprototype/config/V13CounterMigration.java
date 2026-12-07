package dev.combatprototype.config;

import com.electronwill.nightconfig.core.Config;

public final class V13CounterMigration {
    public static boolean migrate(Config config) {
        if (config.<Number>getOrElse("v13CounterRevision", 0).intValue() >= 1) return false;
        if (config.<Number>getOrElse("parry.counterTimeStopWindowTicks", 4).intValue() == 4)
            config.set("parry.counterTimeStopWindowTicks", 6);
        config.set("v13CounterRevision", 1);
        return true;
    }
    private V13CounterMigration() {}
}
