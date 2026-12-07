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
import dev.combatprototype.network.RedEyePresentationPayload;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;

@Mod(value = CombatMod.ID, dist = Dist.CLIENT)
public final class CombatClient {
    private static final Map<UUID, Long> redEyeAudioDeadlines = new HashMap<>();
    private static ClientLevel redEyeAudioLevel;

    public CombatClient(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, ClientAimConfig.SPEC, "combatprototype-aim-client.toml");
        container.registerConfig(ModConfig.Type.CLIENT, ChargeHud.SPEC, "combatprototype-hud-client.toml");
        dev.combatprototype.network.ChargeHudCue.receiver=ChargeHud::receive;
        modBus.addListener(ClientCombatAim::registerKeys);
        modBus.addListener(CombatInputHandler::registerKeys);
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
        RedEyePresentationPayload.clientReceiver = CombatClient::playRedEyeWarning;
        NeoForge.EVENT_BUS.addListener(CombatClient::unloadRedEyeAudio);
        dev.combatprototype.defense.BodyslamManager.clientActor = ClientBodyslamState::isActor;
        dev.combatprototype.defense.BodyslamManager.clientLow = ClientBodyslamState::isLow;
        dev.combatprototype.defense.BodyslamManager.clientControlled = ClientBodyslamState::isControlled;
        CombatNetworking.clientNetworkValidationReceiver = NetworkValidationClient::receive;
        dev.combatprototype.finisher.FinisherManager.clientActive = ClientFinisherState::isActive;
        TimeStopGrabManager.clientActive = ClientGrabState::isActive;
        EntityFreezeManager.clientFrozen = ClientFreezeState::isFrozen;
        EntityFreezeManager.clientEnforce = ClientFreezeState::enforce;
        CombatStatus.clientOrdinaryPhased = entity -> entity == Minecraft.getInstance().player && ClientParryState.isOrdinaryPhased();
        CombatStatus.clientIntangible =
                entity -> ClientDerivedSkills.active(dev.combatprototype.network.DerivedSkillStatePayload.PHASE_COLLISION, entity);
        CombatStatus.clientPhased = entity -> entity == Minecraft.getInstance().player ? ClientParryState.isPhased()
                : CombatStatus.clientIntangible.test(entity);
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

    private static void playRedEyeWarning(RedEyePresentationPayload state) {
        var level = Minecraft.getInstance().level;
        if (!claimRedEyeWarningAudio(state, level)) return;
        var entity = level.getEntity(state.entityId());
        var at = state.eyePosition();
        level.playLocalSound(at.x, at.y, at.z, SoundEvents.EVOKER_PREPARE_ATTACK,
                entity == null ? SoundSource.HOSTILE : entity.getSoundSource(), 0.8F, 1.25F, false);
    }

    public static boolean claimRedEyeWarningAudio(RedEyePresentationPayload state, ClientLevel level) {
        if (level == null || !level.dimension().location().equals(state.dimension())
                || state.remainingTicks(level.getGameTime()) <= 0 || !Double.isFinite(state.eyePosition().lengthSqr())) return false;
        var entity = level.getEntity(state.entityId());
        if (entity != null && (!(entity instanceof LivingEntity) || !entity.isAlive() || !entity.getUUID().equals(state.entityUuid()))) return false;
        if (redEyeAudioLevel != level) {
            redEyeAudioDeadlines.clear();
            redEyeAudioLevel = level;
        }
        long sentAt = state.expiresAt() - state.ticks();
        redEyeAudioDeadlines.values().removeIf(deadline -> deadline <= sentAt);
        var previous = redEyeAudioDeadlines.get(state.entityUuid());
        if (previous != null && previous >= state.expiresAt()) return false;
        redEyeAudioDeadlines.put(state.entityUuid(), state.expiresAt());
        return true;
    }

    private static void unloadRedEyeAudio(LevelEvent.Unload event) {
        if (event.getLevel() != redEyeAudioLevel) return;
        redEyeAudioDeadlines.clear();
        redEyeAudioLevel = null;
    }
}
