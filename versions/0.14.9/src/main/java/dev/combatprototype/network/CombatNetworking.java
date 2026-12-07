package dev.combatprototype.network;

import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.aim.AimedActions;
import dev.combatprototype.aim.TargetLock;
import dev.combatprototype.charge.SlashCooldown;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.attack.KnockbackWallCollision;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.defense.DerivedSkillInput;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.defense.ParryClockSync;
import dev.combatprototype.defense.ParryEligibilityHistory;
import dev.combatprototype.gametest.StageSixClientValidation;
import dev.combatprototype.gametest.ClientInputValidation;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.input.DerivedInputReceipt;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import dev.combatprototype.CombatMod;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.HandlerThread;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class CombatNetworking {
    public static final String CORE_PROTOCOL = "15";
    public static final String DIMENSION_CUT_PROTOCOL = "14";
    public static final String EXTRA_SKILLS_PROTOCOL = "1";
    public static Consumer<ChargeStatePayload> clientReceiver = ignored -> {};
    public static Consumer<ActionLocksPayload> clientActionLocksReceiver = ignored -> {};
    public static Consumer<AttackWindupStatePayload> clientWindupReceiver = ignored -> {};
    public static Consumer<StunStatePayload> clientStunReceiver = ignored -> {};
    public static Consumer<SlashStatePayload> clientSlashReceiver = ignored -> {};
    public static Consumer<ParryStatePayload> clientParryReceiver = ignored -> {};
    public static Consumer<CounterStopStatePayload> clientCounterStopReceiver = ignored -> {};
    public static Consumer<FreezeStatePayload> clientFreezeReceiver = ignored -> {};
    public static Consumer<ParryClockProbePayload> clientParryClockReceiver = ignored -> {};
    public static Consumer<GrabStatePayload> clientGrabReceiver = ignored -> {};
    public static Consumer<InputValidationPlanPayload> clientInputValidationReceiver = ignored -> {};
    public static Consumer<FinisherStatePayload> clientFinisherReceiver = ignored -> {};
    public static Consumer<NetworkValidationPlanPayload> clientNetworkValidationReceiver = ignored -> {};
    public static Consumer<DimensionCutStatePayload> clientDimensionCutReceiver = ignored -> {};
    public static Consumer<DerivedSkillStatePayload> clientDerivedSkillReceiver = ignored -> {};
    public static Consumer<BodyslamStatePayload> clientBodyslamReceiver = ignored -> {};
    public static Consumer<BodyslamFocusPayload> clientBodyslamFocusReceiver = ignored -> {};
    public static Consumer<UltimateCooldownPayload> clientUltimateCooldownReceiver = ignored -> {};
    public static Consumer<TargetLockStatePayload> clientTargetLockReceiver = ignored -> {};
    public static Consumer<CombatFacingPayload> clientCombatFacingReceiver = ignored -> {};
    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar(CORE_PROTOCOL);
        var aim = event.registrar("1").optional();
        aim.executesOn(HandlerThread.NETWORK).playToServer(CombatAimInputPayload.TYPE, CombatAimInputPayload.CODEC,
                (data, context) -> DerivedInputReceipt.enqueue(context, nanos -> {
                    if (context.player() instanceof ServerPlayer player) AimedActions.receive(player, data, nanos);
                }));
        aim.playToServer(TargetLockInputPayload.TYPE, TargetLockInputPayload.CODEC, (data, context) -> {
            if (context.player() instanceof ServerPlayer player) TargetLock.handle(player, data);
        });
        aim.playToClient(TargetLockStatePayload.TYPE, TargetLockStatePayload.CODEC, (data, context) -> clientTargetLockReceiver.accept(data));
        aim.playToClient(CombatFacingPayload.TYPE, CombatFacingPayload.CODEC, (data, context) -> clientCombatFacingReceiver.accept(data));
        var extraSkills = event.registrar(EXTRA_SKILLS_PROTOCOL).optional();
        extraSkills.playToServer(AxeDefenseInputPayload.TYPE, AxeDefenseInputPayload.CODEC, (data, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                if (data.action()==AxeDefenseInputPayload.AIR_SWING) AxeVisualPayload.airSwing(player);
                else AxeDefense.handle(player, data);
            }
        });
        extraSkills.executesOn(HandlerThread.NETWORK).playToServer(DerivedSkillInputPayload.TYPE, DerivedSkillInputPayload.CODEC,
                (data, context) -> DerivedInputReceipt.enqueue(context, nanos -> {
                    if (context.player() instanceof ServerPlayer player) DerivedSkillInput.handle(player, data, nanos);
                }));
        extraSkills.playToClient(DerivedSkillStatePayload.TYPE, DerivedSkillStatePayload.CODEC,
                (data, context) -> clientDerivedSkillReceiver.accept(data));
        var presentation = event.registrar("1").optional();
        presentation.playToClient(MissRecoveryPayload.TYPE, MissRecoveryPayload.CODEC, (data, context) -> MissRecoveryPayload.receiver.accept(data));
        presentation.playToClient(DomainVisualPayload.TYPE, DomainVisualPayload.CODEC,
                (data, context) -> DomainVisualPayload.clientReceiver.accept(data));
        presentation.playToClient(TrialPose.TYPE,TrialPose.CODEC,(data,context)->TrialPose.receiver.accept(data));
        presentation.playToClient(GuideAttributePayload.TYPE, GuideAttributePayload.CODEC, (data, context) -> GuideAttributePayload.receiver.accept(data));
        presentation.playToClient(ChargeHudCue.TYPE, ChargeHudCue.CODEC, (data, context) -> ChargeHudCue.receiver.accept(data));
        presentation.playToClient(MeleeVisualPayload.TYPE, MeleeVisualPayload.CODEC, (data, context) -> MeleeVisualPayload.clientReceiver.accept(data));
        presentation.playToClient(AxeVisualPayload.TYPE, AxeVisualPayload.CODEC, (data, context) -> AxeVisualPayload.clientReceiver.accept(data));
        presentation.playToClient(AmaterasuVisualPayload.TYPE, AmaterasuVisualPayload.CODEC,
                (data, context) -> AmaterasuVisualPayload.clientReceiver.accept(data));
        // Additive optional extension. Existing core codecs and their version stay compatible.
        var dimensionCut = event.registrar(DIMENSION_CUT_PROTOCOL).optional();
        dimensionCut.playToServer(DimensionCutInputPayload.TYPE, DimensionCutInputPayload.CODEC, (data, context) -> {
            if (context.player() instanceof ServerPlayer player) DimensionCutManager.handle(player, data);
        });
        dimensionCut.playToClient(DimensionCutStatePayload.TYPE, DimensionCutStatePayload.CODEC,
                (data, context) -> clientDimensionCutReceiver.accept(data));
        var ultimates = event.registrar("1").optional();
        ultimates.playToServer(BodyslamInputPayload.TYPE, BodyslamInputPayload.CODEC, (data, context) -> {
            if (context.player() instanceof ServerPlayer player && player.connection.hasChannel(BodyslamStatePayload.TYPE))
                dev.combatprototype.defense.BodyslamManager.handle(player, data.edge());
        });
        event.registrar("2").optional().playToClient(BodyslamStatePayload.TYPE, BodyslamStatePayload.CODEC,
                (data, context) -> clientBodyslamReceiver.accept(data));
        ultimates.playToClient(BodyslamFocusPayload.TYPE, BodyslamFocusPayload.CODEC,
                (data, context) -> clientBodyslamFocusReceiver.accept(data));
        ultimates.playToClient(UltimateCooldownPayload.TYPE, UltimateCooldownPayload.CODEC, (data, context) -> clientUltimateCooldownReceiver.accept(data));
        var receipt = registrar.executesOn(HandlerThread.NETWORK);
        receipt.playToServer(PhaseDashInputPayload.TYPE, PhaseDashInputPayload.CODEC, (data, context) ->
                DerivedInputReceipt.enqueue(context, nanos -> {
                    if (context.player() instanceof ServerPlayer player) PhaseDashManager.handle(player, data, nanos);
                }));
        registrar.playToClient(ActionLocksPayload.TYPE, ActionLocksPayload.CODEC, (data, context) -> clientActionLocksReceiver.accept(data));
        receipt.playToServer(FinisherInputPayload.TYPE, FinisherInputPayload.CODEC, (data, context) ->
                DerivedInputReceipt.enqueue(context, nanos -> {
                    if (context.player() instanceof ServerPlayer player) FinisherManager.handle(player, data, nanos);
                }));
        registrar.playToClient(FinisherStatePayload.TYPE,FinisherStatePayload.CODEC,(data,context)->clientFinisherReceiver.accept(data));
        registrar.playToClient(ParryClockProbePayload.TYPE, ParryClockProbePayload.CODEC, (data, context) -> clientParryClockReceiver.accept(data));
        registrar.playToServer(ParryClockReplyPayload.TYPE, ParryClockReplyPayload.CODEC, (data, context) -> {
            if (context.player() instanceof ServerPlayer player) ParryClockSync.reply(player, data);
        });
        receipt.playToServer(ChargeInputPayload.TYPE, ChargeInputPayload.CODEC, (data, context) ->
                DerivedInputReceipt.enqueue(context, nanos -> {
                    if (context.player() instanceof ServerPlayer player) receiveCharge(player, data, nanos);
                }));
        registrar.playToClient(ChargeStatePayload.TYPE, ChargeStatePayload.CODEC, (data, context) -> clientReceiver.accept(data));
        registrar.playToClient(StunStatePayload.TYPE, StunStatePayload.CODEC, (data, context) -> clientStunReceiver.accept(data));
        registrar.playToServer(SlashAimPayload.TYPE, SlashAimPayload.CODEC, (data, context) -> {
            if (context.player() instanceof ServerPlayer player) SwordSlashHandler.acceptAim(player, data);
        });
        registrar.playToClient(SlashStatePayload.TYPE, SlashStatePayload.CODEC, (data, context) -> clientSlashReceiver.accept(data));
        registrar.playToServer(ParryInputPayload.TYPE, ParryInputPayload.CODEC, (data, context) -> {
            if (context.player() instanceof ServerPlayer player && !StageSixClientValidation.deferInput(player, data)) {
                ParryManager.handle(player, data);
                ClientInputValidation.observeParry(player, data);
                dev.combatprototype.gametest.RealtimeNetworkValidation.observeParry(player,data);
            }
        });
        registrar.playToClient(ParryStatePayload.TYPE, ParryStatePayload.CODEC, (data, context) -> clientParryReceiver.accept(data));
        registrar.playToClient(FreezeStatePayload.TYPE, FreezeStatePayload.CODEC, (data, context) -> clientFreezeReceiver.accept(data));
        registrar.playToClient(GrabStatePayload.TYPE, GrabStatePayload.CODEC, (data, context) -> clientGrabReceiver.accept(data));
        var validation = registrar.optional();
        validation.playToClient(CounterStopStatePayload.TYPE, CounterStopStatePayload.CODEC, (data, context) -> clientCounterStopReceiver.accept(data));
        validation.playToClient(AttackWindupStatePayload.TYPE, AttackWindupStatePayload.CODEC,
                (data, context) -> clientWindupReceiver.accept(data));
        validation.playToClient(NetworkValidationPlanPayload.TYPE,NetworkValidationPlanPayload.CODEC,(data,context)->clientNetworkValidationReceiver.accept(data));
        validation.playToServer(NetworkValidationReplyPayload.TYPE,NetworkValidationReplyPayload.CODEC,(data,context)->{if(context.player() instanceof ServerPlayer p)dev.combatprototype.gametest.RealtimeNetworkValidation.reply(p,data);});
        validation.playToClient(InputValidationPlanPayload.TYPE, InputValidationPlanPayload.CODEC,
                (data, context) -> clientInputValidationReceiver.accept(data));
        validation.playToServer(InputValidationReplyPayload.TYPE, InputValidationReplyPayload.CODEC, (data, context) -> {
            if (context.player() instanceof ServerPlayer player) ClientInputValidation.reply(player, data);
        });
    }
    public static void syncActionLocks(ServerPlayer player) {
        if (player.connection != null)
            PacketDistributor.sendToPlayer(player, new ActionLocksPayload(SlashCooldown.remaining(player) > 0, PhaseDashManager.isActorActive(player)));
    }
    private static StunStatePayload stunPayload(LivingEntity entity) {
        return new StunStatePayload(entity.getId(), entity.getUUID(), entity.level().dimension().location(),
                StunManager.remainingTicks(entity), entity.getYRot(), entity.getXRot(), StunManager.hasControlLease(entity));
    }
    public static void syncStun(LivingEntity entity) {
        if (!entity.level().isClientSide) {
            if (entity instanceof ServerPlayer player) ParryEligibilityHistory.observe(player);
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(entity, stunPayload(entity));
            syncFreeLook(entity);
        }
    }
    private static final java.util.Set<java.util.UUID> FREE_LOOK = new java.util.HashSet<>();
    private static DerivedSkillStatePayload freeLookPayload(LivingEntity entity, boolean free) {
        return new DerivedSkillStatePayload(DerivedSkillStatePayload.FREE_LOOK, free, entity.getUUID(), entity.getUUID(),
                entity.level().dimension().location(), entity.position(), 0, entity.level().getGameTime(), Long.MAX_VALUE);
    }
    private static void syncFreeLook(LivingEntity entity) {
        boolean free = StunManager.allowsLook(entity);
        if (free ? !FREE_LOOK.add(entity.getUUID()) : !FREE_LOOK.remove(entity.getUUID())) return;
        DerivedSkillSync.nearby(entity, DerivedSkillStatePayload.FREE_LOOK, free, entity.getUUID(),
                entity.level().getGameTime(), Long.MAX_VALUE);
    }
    @SubscribeEvent public static void serverStopped(net.neoforged.neoforge.event.server.ServerStoppedEvent e) { FREE_LOOK.clear(); }
    private static FreezeStatePayload freezePayload(Entity entity) {
        var anchor = EntityFreezeManager.anchorPosition(entity);
        return new FreezeStatePayload(entity.getId(), entity.getUUID(), entity.level().dimension().location(), EntityFreezeManager.isFrozen(entity),
                anchor.x, anchor.y, anchor.z, EntityFreezeManager.frozenYaw(entity), EntityFreezeManager.frozenPitch(entity),
                EntityFreezeManager.frozenTickCount(entity), EntityFreezeManager.frozenBodyYaw(entity), EntityFreezeManager.frozenHeadYaw(entity));
    }
    public static void syncFreeze(Entity entity) {
        KnockbackWallCollision.freezeClockChanged(entity);
        if (entity.level().isClientSide) return;
        if (entity instanceof LivingEntity living) StunManager.freezeClockChanged(living);
        if (entity instanceof ServerPlayer player && EntityFreezeManager.isFrozen(player)) ChargeManager.cancel(player);
        if (entity instanceof ServerPlayer player) ParryEligibilityHistory.observe(player);
        syncFreezeFacing(entity);
        if (entity instanceof LivingEntity living && StunManager.isStunned(living)) syncStun(living);
    }
    /** A temporary gaze can change the rendered anchor without changing any freeze source or clock. */
    public static void syncFreezeFacing(Entity entity) {
        if (!entity.level().isClientSide) PacketDistributor.sendToPlayersTrackingEntityAndSelf(entity, freezePayload(entity));
    }
    @SubscribeEvent public static void frozenTick(EntityTickEvent.Post event) {
        Entity entity = event.getEntity();
        if (!entity.level().isClientSide && (entity.level().getGameTime() % 10 == 0) && EntityFreezeManager.isFrozen(entity)) syncFreeze(entity);
    }
    @SubscribeEvent public static void frozenPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && player.level().getGameTime() % 10 == 0 && EntityFreezeManager.isFrozen(player)) syncFreeze(player);
    }
    @SubscribeEvent
    public static void tracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer observer && event.getTarget() instanceof LivingEntity target && StunManager.isStunned(target)) {
            PacketDistributor.sendToPlayer(observer, stunPayload(target));
            if (StunManager.allowsLook(target)) DerivedSkillSync.send(observer, freeLookPayload(target, true));
        }
        if (event.getEntity() instanceof ServerPlayer observer && EntityFreezeManager.isFrozen(event.getTarget()))
            PacketDistributor.sendToPlayer(observer, freezePayload(event.getTarget()));
    }
    public static void receiveCharge(ServerPlayer player, ChargeInputPayload data, long nanos) {
        ChargeManager.handle(player, data, nanos);
        ClientInputValidation.observeCharge(player, data);
        dev.combatprototype.gametest.RealtimeNetworkValidation.observeCharge(player, data);
    }

    private CombatNetworking() {}
}
