package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.TimeStopGrabEvent;
import dev.combatprototype.network.GrabStatePayload;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Input ownership cache only; future animation models may subscribe to server milestones separately. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientGrabState {
    private static final Map<UUID, GrabStatePayload> STATES = new HashMap<>();
    public static void receive(GrabStatePayload payload) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimension().location().equals(payload.dimension()) || payload.token() <= 0
                || payload.hitIndex() < 0 || payload.hitIndex() > 16 || payload.stage() < 0 || payload.stage() > TimeStopGrabEvent.Stage.CANCEL.ordinal()) return;
        GrabStatePayload previous = STATES.get(payload.actorUuid());
        if (previous != null && (previous.token() > payload.token() || previous.token() == payload.token() && previous.stage() > payload.stage())) return;
        STATES.put(payload.actorUuid(), payload);
        if (mc.player != null && mc.player.getUUID().equals(payload.actorUuid()) && active(payload)) CombatInputHandler.interrupt();
    }
    private static boolean active(GrabStatePayload p) { return p.stage() <= TimeStopGrabEvent.Stage.HIT.ordinal(); }
    public static boolean isActive(Entity actor) {
        GrabStatePayload p = STATES.get(actor.getUUID());
        return p != null && p.actorId() == actor.getId() && p.dimension().equals(actor.level().dimension().location()) && active(p);
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var level = Minecraft.getInstance().level;
        if (level == null) STATES.clear();
        else STATES.values().removeIf(p -> !p.dimension().equals(level.dimension().location()) || level.getEntity(p.actorId()) == null);
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { STATES.clear(); }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone event) { STATES.clear(); }
    private ClientGrabState() {}
}
