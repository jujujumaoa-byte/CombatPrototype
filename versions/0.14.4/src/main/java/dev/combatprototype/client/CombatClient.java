package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.client.aim.ClientAimConfig;
import dev.combatprototype.client.aim.ClientCombatAim;
import dev.combatprototype.client.aim.ClientCombatFacing;
import dev.combatprototype.client.aim.OptionalPerspectiveCamera;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.network.CombatNetworking;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

@Mod(value = CombatMod.ID, dist = Dist.CLIENT)
public final class CombatClient {
    public CombatClient(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, ClientAimConfig.SPEC, "combatprototype-aim-client.toml");
        container.registerConfig(ModConfig.Type.CLIENT, ChargeHud.SPEC, "combatprototype-hud-client.toml");
        dev.combatprototype.network.ChargeHudCue.receiver=ChargeHud::receive;
        modBus.addListener(ClientCombatAim::registerKeys);
        modBus.addListener(OptionalPerspectiveCamera::setup);
        CombatNetworking.clientTargetLockReceiver = ClientCombatAim::receive;
        CombatNetworking.clientCombatFacingReceiver = ClientCombatFacing::receive;
        dev.combatprototype.network.TrialPose.receiver=TrialPoseView::receive;
        CombatNetworking.clientReceiver = CombatInputHandler::receive;
        CombatNetworking.clientActionLocksReceiver = ClientActionLocks::receive;
        CombatNetworking.clientWindupReceiver = CombatInputHandler::receiveWindup;
        dev.combatprototype.network.MissRecoveryPayload.receiver=CombatInputHandler::recoverMiss;
        dev.combatprototype.attack.AttackWindup.clientPhase = CombatInputHandler::windupPhase;
        CombatNetworking.clientStunReceiver = ClientStunState::receive;
        CombatNetworking.clientSlashReceiver = ClientSlashState::receive;
        CombatNetworking.clientParryReceiver = data -> {
            if (!ClientInputValidationRunner.deferParry(data)) ClientParryState.receive(data);
        };
        CombatNetworking.clientCounterStopReceiver = ClientParryState::receiveCounter;
        CombatNetworking.clientFreezeReceiver = ClientFreezeState::receive;
        CombatNetworking.clientParryClockReceiver = ClientParryClock::receive;
        CombatNetworking.clientGrabReceiver = ClientGrabState::receive;
        CombatNetworking.clientInputValidationReceiver = ClientInputValidationRunner::receive;
        CombatNetworking.clientFinisherReceiver = ClientFinisherState::receive;
        CombatNetworking.clientDimensionCutReceiver = ClientDimensionCutState::receive;
        CombatNetworking.clientDerivedSkillReceiver = ClientDerivedSkills::receive;
        CombatNetworking.clientBodyslamReceiver = ClientBodyslamState::receive;
        CombatNetworking.clientBodyslamFocusReceiver = ClientBodyslamFocus::receive;
        dev.combatprototype.defense.BodyslamFocus.clientTurnLocked = ClientBodyslamFocus::locksTurn;
        CombatNetworking.clientUltimateCooldownReceiver = ClientUltimateState::receive;
        dev.combatprototype.defense.BodyslamManager.clientActor = ClientBodyslamState::isActor;
        dev.combatprototype.defense.BodyslamManager.clientLow = ClientBodyslamState::isLow;
        dev.combatprototype.defense.BodyslamManager.clientControlled = ClientBodyslamState::isControlled;
        CombatNetworking.clientNetworkValidationReceiver = NetworkValidationClient::receive;
        dev.combatprototype.finisher.FinisherManager.clientActive = ClientFinisherState::isActive;
        TimeStopGrabManager.clientActive = ClientGrabState::isActive;
        EntityFreezeManager.clientFrozen = ClientFreezeState::isFrozen;
        EntityFreezeManager.clientEnforce = ClientFreezeState::enforce;
        CombatStatus.clientPhased = entity -> entity == Minecraft.getInstance().player ? ClientParryState.isPhased()
                : ClientDerivedSkills.active(dev.combatprototype.network.DerivedSkillStatePayload.PHASE_COLLISION, entity);
        PhaseDashManager.clientActive = ClientActionLocks::dashing;
        StunManager.clientStunned = ClientStunState::isStunned;
        StunManager.clientFreeLook = entity -> ClientDerivedSkills.active(dev.combatprototype.network.DerivedSkillStatePayload.FREE_LOOK, entity);
        dev.combatprototype.defense.SusanooManager.clientActive =
                entity -> ClientDerivedSkills.active(dev.combatprototype.network.DerivedSkillStatePayload.SUSANOO_GRAB, entity);
        dev.combatprototype.defense.DomainSkills.clientGardenShell = ClientDerivedSkills::gardenShell;
        dev.combatprototype.defense.DomainSkills.clientHidden =
                entity -> ClientDerivedSkills.active(dev.combatprototype.network.DerivedSkillStatePayload.GARDEN, entity);
        ChargeControl.clientCharging = player -> player == Minecraft.getInstance().player && CombatInputHandler.isCharging();
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
    }
}
