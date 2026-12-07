package dev.combatprototype.config;

import com.electronwill.nightconfig.core.Config;
import java.util.Map;

/** One-time, per-file migration. Unchanged settings and later revisions are never reset. */
public final class BalanceMigration {
    public static boolean migrate(Config config) {
        Number revision = config.getOrElse("balanceRevision", 0);
        if (revision.intValue() >= 7) return false;
        Number punch = config.getOrElse("charge.punchChargeTicks", 60);
        if (punch.intValue() != 50 && punch.intValue() != 60) config.set("charge.punchChargeTicks", 60);
        Map<String, Object> overrides = Map.ofEntries(
                Map.entry("charge.swordChargeTicks", 120), Map.entry("slash.healthLoss", 60.0),
                Map.entry("slash.stunTicks", 60), Map.entry("timeStop.durationTicks", 180),
                Map.entry("punch.wallBonusDamage", 5.0), Map.entry("punch.wallStunTicks", 40),
                Map.entry("parry.timeStopLastTick", 2), Map.entry("parry.phaseLastTick", 13),
                Map.entry("parry.windowLastTick", 30), Map.entry("parry.failureCooldownTicks", 20),
                Map.entry("parry.timeStopSuccessCooldownTicks", 100), Map.entry("parry.phaseSuccessCooldownTicks", 60),
                Map.entry("parry.dodgeSuccessCooldownTicks", 40), Map.entry("evasion.phaseTicks", 60));
        overrides.forEach(config::set);
        for (String retired : new String[] {"punch.wallFullStunSpeed", "punch.wallStunMinimumTicks", "punch.wallStunMaximumTicks",
                "timeStop.chargeCompensationTicks", "parry.successCooldownTicks"}) config.remove(retired);
        config.set("balanceRevision", 7);
        return true;
    }
    private BalanceMigration() {}
}
