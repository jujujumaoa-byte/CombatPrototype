package dev.combatprototype;

import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.config.ConfigMigration;
import dev.combatprototype.network.CombatNetworking;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

@Mod(CombatMod.ID)
public final class CombatMod {
    public static final String ID = "combatprototype";
    public CombatMod(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, CombatConfig.SPEC);
        modBus.addListener(ConfigMigration::loaded);
        modBus.addListener(CombatNetworking::register);
        StunManager.stateChanged = CombatNetworking::syncStun;
        StunManager.externallyFrozen = EntityFreezeManager::isFrozen;
        EntityFreezeManager.stateChanged = CombatNetworking::syncFreeze;
        BuiltinDefenseEffects.register();
    }
}
