package dev.combatprototype.client.aim;

import dev.combatprototype.CombatMod;
import dev.combatprototype.client.ClientBodyslamState;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.CombatFacingPayload;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientCombatFacing {
    private static final Map<UUID, CombatFacingPayload> FRAMES = new HashMap<>();

    public static void receive(CombatFacingPayload data) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimension().location().equals(data.dimension())) return;
        var old = FRAMES.get(data.actor());
        if (old != null && old.revision() > data.revision()) return;
        if (data.end() <= data.start()) {
            if (old != null && old.revision() == data.revision()) {
                long end = Math.min(old.end(), mc.level.getGameTime() + 2);
                FRAMES.put(data.actor(), new CombatFacingPayload(old.actor(), old.dimension(), old.revision(), old.start(), end, old.yaw(), old.pitch()));
            }
        }
        else if (Float.isFinite(data.yaw()) && Float.isFinite(data.pitch()) && data.end() - data.start() <= 40)
            FRAMES.put(data.actor(), data);
    }

    public static float yaw(LivingEntity entity, float original, float partial) {
        var frame = frame(entity);
        return frame == null ? original : Mth.rotLerp(weight(entity, frame, partial), original, frame.yaw());
    }

    public static float pitch(LivingEntity entity, float original, float partial) {
        var frame = frame(entity);
        return frame == null ? original : Mth.lerp(weight(entity, frame, partial), original, frame.pitch());
    }

    private static CombatFacingPayload frame(LivingEntity entity) {
        if (!(entity instanceof Player) || !entity.isAlive() || entity.isPassenger() || !ClientAimConfig.CROSSHAIR.get()
                || StunManager.isStunned(entity) || EntityFreezeManager.isFrozen(entity) || ClientBodyslamState.isActor(entity)) return null;
        var frame = FRAMES.get(entity.getUUID());
        return frame != null && entity.level().dimension().location().equals(frame.dimension()) ? frame : null;
    }

    private static float weight(LivingEntity entity, CombatFacingPayload data, float partial) {
        double now = entity.level().getGameTime() + partial;
        return (float) Math.clamp(Math.min((now - data.start()) / 1.25, (data.end() - now) / 2), 0, 1);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var level = Minecraft.getInstance().level;
        FRAMES.values().removeIf(frame -> level == null || !level.dimension().location().equals(frame.dimension()) || level.getGameTime() >= frame.end());
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { FRAMES.clear(); }
    private ClientCombatFacing() {}
}
