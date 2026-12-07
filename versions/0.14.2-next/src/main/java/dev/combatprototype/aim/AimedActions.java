package dev.combatprototype.aim;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.defense.BodyslamManager;
import dev.combatprototype.defense.DerivedSkillInput;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.network.BodyslamInputPayload;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.CombatAimInputPayload;
import dev.combatprototype.network.CombatNetworking;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.network.DimensionCutInputPayload;
import dev.combatprototype.network.FinisherInputPayload;
import dev.combatprototype.network.PhaseDashInputPayload;
import dev.combatprototype.network.SlashAimPayload;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class AimedActions {
    private static final Map<ServerPlayer, InputClock> CLOCKS = new IdentityHashMap<>();

    private static final class InputClock {
        long sequence, tick = Long.MIN_VALUE;
        int samples;
        boolean reserve(long now) {
            if (tick != now) { tick = now; samples = 0; }
            return ++samples <= 12;
        }
    }

    public static void receive(ServerPlayer player, CombatAimInputPayload packet, long receiptNanos) {
        if (packet.playerId() != player.getId() || !packet.dimension().equals(player.level().dimension().location())) return;
        InputClock clock = CLOCKS.computeIfAbsent(player, ignored -> new InputClock());
        if (packet.sequence() <= clock.sequence) return;
        clock.sequence = packet.sequence();
        var view = packet.view();
        var input = packet.input();
        boolean eligibleFrame = CombatConfig.COMBAT_AIM_ENABLED.get() && view.valid() && clock.reserve(player.level().getGameTime())
                && System.nanoTime() - receiptNanos < 650_000_000L;
        boolean useLock = !(input instanceof DimensionCutInputPayload || input instanceof SlashAimPayload);
        var aim = eligibleFrame ? CombatAim.resolve(player, view, useLock ? TargetLock.assist(player, view) : null) : null;
        CombatAim.run(player, aim, () -> {
            switch (input) {
                case ChargeInputPayload data -> CombatNetworking.receiveCharge(player, data, receiptNanos);
                case DerivedSkillInputPayload data -> {
                    if (player.connection.hasChannel(DerivedSkillInputPayload.TYPE)) DerivedSkillInput.handle(player, data, receiptNanos);
                }
                case PhaseDashInputPayload data -> PhaseDashManager.handle(player, data, receiptNanos);
                case FinisherInputPayload data -> FinisherManager.handle(player, data, receiptNanos);
                case DimensionCutInputPayload data -> {
                    if (player.connection.hasChannel(DimensionCutInputPayload.TYPE)) DimensionCutManager.handle(player, data);
                }
                case BodyslamInputPayload data -> {
                    if (player.connection.hasChannel(dev.combatprototype.network.BodyslamStatePayload.TYPE)) BodyslamManager.handle(player, data.edge());
                }
                case SlashAimPayload data -> {
                    if (aim != null && !SwordSlashHandler.acceptCameraAim(player, data)) ChargeManager.rememberSwordAim(player, data.token(), aim);
                }
                default -> { }
            }
        });
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { CLOCKS.remove(e.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone e) { CLOCKS.remove(e.getOriginal()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) { CLOCKS.clear(); }
    private AimedActions() {}
}
