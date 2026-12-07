package dev.combatprototype.config;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.event.config.ModConfigEvent;

/** NeoForge corrects/backs up obsolete keys before Loading; the migration updates retained legacy values. */
public final class ConfigMigration {
    public static void loaded(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() != CombatConfig.SPEC) return;
        // getFullPath throws for a remote synchronized config; it does not return null.
        try { event.getConfig().getFullPath(); }
        catch (IllegalStateException remoteConfig) { return; }
        var loaded = event.getConfig().getLoadedConfig();
        if (loaded == null) return;
        boolean balanceChanged = BalanceMigration.migrate(loaded.config());
        boolean rangeChanged = CrossbowRangeMigration.migrate(loaded.config());
        Number grabRevision = loaded.config().getOrElse("timeStopGrab.presentationRevision", 0);
        if (grabRevision.intValue() < 1) {
            var path = event.getConfig().getFullPath();
            try {
                if (java.nio.file.Files.exists(path)) java.nio.file.Files.copy(path,
                        path.resolveSibling(path.getFileName() + ".before-grab-v0831-" + java.util.UUID.randomUUID()));
            } catch (java.io.IOException error) { throw new IllegalStateException("Cannot preserve pre-grab configuration", error); }
        }
        boolean grabChanged = GrabPresentationMigration.migrate(loaded.config());
        if (!balanceChanged && !rangeChanged && !grabChanged) return;
        CombatConfig.SPEC.afterReload();
        loaded.save();
        LogUtils.getLogger().info("CombatPrototype migrated {}: V0.7 balanceChanged={}, crossbow64RangeChanged={}, grabPresentationChanged={}", event.getConfig().getFileName(), balanceChanged, rangeChanged, grabChanged);
    }
    private ConfigMigration() {}
}
