package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.network.CombatNetworking;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

@Mod(value = CombatMod.ID, dist = Dist.CLIENT)
public final class CombatClient {
    public CombatClient(ModContainer container) {
        CombatNetworking.clientReceiver = CombatInputHandler::receive;
        CombatNetworking.clientActionLocksReceiver = ClientActionLocks::receive;
        CombatNetworking.clientStunReceiver = ClientStunState::receive;
        CombatNetworking.clientSlashReceiver = ClientSlashState::receive;
        CombatNetworking.clientParryReceiver = data -> {
            if (!ClientInputValidationRunner.deferParry(data)) ClientParryState.receive(data);
        };
        CombatNetworking.clientFreezeReceiver = ClientFreezeState::receive;
        CombatNetworking.clientParryClockReceiver = ClientParryClock::receive;
        CombatNetworking.clientGrabReceiver = ClientGrabState::receive;
        CombatNetworking.clientInputValidationReceiver = ClientInputValidationRunner::receive;
        CombatNetworking.clientFinisherReceiver = ClientFinisherState::receive;
        CombatNetworking.clientDimensionCutReceiver = ClientDimensionCutState::receive;
        CombatNetworking.clientNetworkValidationReceiver = NetworkValidationClient::receive;
        dev.combatprototype.finisher.FinisherManager.clientActive = ClientFinisherState::isActive;
        TimeStopGrabManager.clientActive = ClientGrabState::isActive;
        EntityFreezeManager.clientFrozen = ClientFreezeState::isFrozen;
        EntityFreezeManager.clientEnforce = ClientFreezeState::enforce;
        CombatStatus.clientPhased = entity -> entity == Minecraft.getInstance().player && ClientParryState.isPhased();
        PhaseDashManager.clientActive = ClientActionLocks::dashing;
        StunManager.clientStunned = ClientStunState::isStunned;
        ChargeControl.clientCharging = player -> player == Minecraft.getInstance().player && CombatInputHandler.isCharging();
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
    }
}
