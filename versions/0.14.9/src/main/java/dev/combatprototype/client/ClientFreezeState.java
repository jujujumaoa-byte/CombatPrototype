package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.network.FreezeStatePayload;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.minecraft.network.chat.Component;

/** A server-owned anchor mirror; no local timeout invents a thaw while the server still owns a source. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientFreezeState {
    private record Frame(FreezeStatePayload state, long receivedAt) {}
    private static final Map<UUID, Frame> ACTIVE = new HashMap<>();
    public static void receive(FreezeStatePayload state) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !state.dimension().equals(mc.level.dimension().location())) return;
        if (!Double.isFinite(state.x()) || !Double.isFinite(state.y()) || !Double.isFinite(state.z())
                || !Float.isFinite(state.yaw()) || !Float.isFinite(state.pitch())
                || !Float.isFinite(state.bodyYaw()) || !Float.isFinite(state.headYaw())) return;
        if (state.frozen()) ACTIVE.put(state.entityUuid(), new Frame(state, mc.level.getGameTime()));
        else ACTIVE.remove(state.entityUuid());
        Entity entity = mc.level.getEntity(state.entityId());
        if (entity != null && entity.getUUID().equals(state.entityUuid())) {
            ClientStunState.freezeClockChanged(entity);
            if (state.frozen()) lock(entity, state);
        }
        if (state.frozen() && mc.player != null && state.entityUuid().equals(mc.player.getUUID())) CombatInputHandler.interrupt();
    }
    public static boolean isFrozen(Entity entity) {
        return isFrozenIdentity(entity.getUUID(), entity.getId(), entity.level().dimension().location());
    }
    public static boolean isFrozenIdentity(UUID uuid, int id, ResourceLocation dimension) {
        Frame frame = ACTIVE.get(uuid);
        return frame != null && frame.state.entityId() == id && frame.state.dimension().equals(dimension);
    }
    /** Called before/after real entity dispatch, including passengers whose caller increments age. */
    public static void enforce(Entity entity) {
        if (!entity.level().isClientSide) return;
        Frame frame = ACTIVE.get(entity.getUUID());
        if (frame != null && frame.state.entityId() == entity.getId()
                && frame.state.dimension().equals(entity.level().dimension().location())) lock(entity, frame.state);
    }
    private static void lock(Entity entity, FreezeStatePayload state) {
        entity.setPos(state.x(), state.y(), state.z());
        entity.setYRot(state.yaw()); entity.setXRot(state.pitch());
        entity.yRotO = state.yaw(); entity.xRotO = state.pitch();
        entity.xo = state.x(); entity.yo = state.y(); entity.zo = state.z();
        // Use the server's first-source anchor, never the receipt time of periodic refresh packets.
        entity.tickCount = state.tickCount();
        if (entity instanceof LivingEntity living) {
            living.yBodyRot = state.bodyYaw(); living.yBodyRotO = state.bodyYaw();
            living.yHeadRot = state.headYaw(); living.yHeadRotO = state.headYaw();
        }
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) { ACTIVE.clear(); return; }
        ACTIVE.entrySet().removeIf(entry -> {
            Frame frame = entry.getValue(); FreezeStatePayload state = frame.state;
            if (!state.dimension().equals(mc.level.dimension().location())) return true;
            Entity entity = mc.level.getEntity(state.entityId());
            if (entity == null) return mc.level.getGameTime() - frame.receivedAt > 100;
            if (!entity.getUUID().equals(state.entityUuid())) return true;
            lock(entity, state); return false;
        });
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void movement(MovementInputUpdateEvent event) {
        if (!isFrozen(event.getEntity())) return;
        var input = event.getInput();
        input.forwardImpulse = 0; input.leftImpulse = 0;
        input.up = false; input.down = false; input.left = false; input.right = false;
        input.jumping = false; input.shiftKeyDown = false;
        event.getEntity().setSprinting(false);
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { ACTIVE.clear(); }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone event) { ACTIVE.clear(); }
    @SubscribeEvent public static void hud(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !isFrozen(mc.player) || mc.options.hideGui) return;
        var graphics = event.getGuiGraphics();
        graphics.drawCenteredString(mc.font, Component.translatable("combatprototype.freeze.active"),
                graphics.guiWidth() / 2, graphics.guiHeight() / 2 + 60, 0xA7D8FF);
    }
    private ClientFreezeState() {}
}
