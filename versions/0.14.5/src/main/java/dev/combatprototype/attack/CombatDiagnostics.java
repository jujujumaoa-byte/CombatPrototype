package dev.combatprototype.attack;

import com.mojang.logging.LogUtils;
import dev.combatprototype.config.CombatConfig;

/** Opt-in bounded input/attack diagnostics on both sides; no per-tick log traffic. */
public final class CombatDiagnostics {
    public static void log(String format, Object... args) {
        if (Boolean.getBoolean("combatprototype.inputValidation")
                || CombatConfig.SPEC.isLoaded() && CombatConfig.DIAGNOSTIC_LOGGING.get())
            LogUtils.getLogger().info("[combat-diagnostic] " + format, args);
    }
    private CombatDiagnostics() {}
}
