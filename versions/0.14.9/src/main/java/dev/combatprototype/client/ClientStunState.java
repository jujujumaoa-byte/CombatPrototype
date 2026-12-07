package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.network.StunStatePayload;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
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

@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class ClientStunState {
    private static final class State {
        final int id;
        final ResourceLocation dimension;
        final float yaw, pitch;
        long lastTick;
        int remaining;
        boolean frozen;
        final boolean held;
        State(StunStatePayload payload, long now) {
            id = payload.entityId(); dimension = payload.dimension(); yaw = payload.yaw(); pitch = payload.pitch();
            lastTick = now; remaining = payload.remainingTicks();
            held = payload.held();
            frozen = ClientFreezeState.isFrozenIdentity(payload.entityUuid(), id, dimension);
        }
        void advance(UUID uuid, long now) {
            if (now > lastTick && !frozen && !held) remaining = (int) Math.max(0L, (long) remaining - (now - lastTick));
            lastTick = now;
            frozen = ClientFreezeState.isFrozenIdentity(uuid, id, dimension);
        }
    }
    private static final Map<UUID, State> ACTIVE = new HashMap<>();

    public static void receive(StunStatePayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimension().location().equals(payload.dimension())) return;
        if (payload.remainingTicks() <= 0) { ACTIVE.remove(payload.entityUuid()); return; }
        if (!Float.isFinite(payload.yaw()) || !Float.isFinite(payload.pitch())) return;
        ACTIVE.put(payload.entityUuid(), new State(payload, mc.level.getGameTime()));
        if (mc.player != null && payload.entityUuid().equals(mc.player.getUUID())) CombatInputHandler.interrupt();
    }

    public static boolean isStunned(Entity entity) {
        State state = ACTIVE.get(entity.getUUID());
        if (state != null) state.advance(entity.getUUID(), entity.level().getGameTime());
        return state != null && state.id == entity.getId() && state.dimension.equals(entity.level().dimension().location())
                && state.remaining > 0;
    }
    public static void freezeClockChanged(Entity entity) {
        State state = ACTIVE.get(entity.getUUID());
        if (state != null) state.advance(entity.getUUID(), entity.level().getGameTime());
    }

    public static void lockRotation(LivingEntity entity) {
        State state = ACTIVE.get(entity.getUUID());
        if (state == null || !isStunned(entity) || dev.combatprototype.control.StunManager.allowsLook(entity)) return;
        entity.setYRot(state.yaw); entity.setXRot(state.pitch);
        entity.setYHeadRot(state.yaw); entity.setYBodyRot(state.yaw);
        entity.yRotO = state.yaw; entity.xRotO = state.pitch;
        entity.yHeadRotO = state.yaw; entity.yBodyRotO = state.yaw;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void movement(MovementInputUpdateEvent event) {
        if (!isStunned(event.getEntity())) return;
        var input = event.getInput();
        input.forwardImpulse = 0; input.leftImpulse = 0;
        input.up = false; input.down = false; input.left = false; input.right = false;
        input.jumping = false; input.shiftKeyDown = false;
        event.getEntity().setSprinting(false);
        lockRotation(event.getEntity());
    }
    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) { ACTIVE.clear(); return; }
        ACTIVE.entrySet().removeIf(entry -> {
            State state = entry.getValue(); state.advance(entry.getKey(), mc.level.getGameTime());
            return !mc.level.dimension().location().equals(state.dimension) || state.remaining <= 0;
        });
        if (mc.player != null) lockRotation(mc.player);
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { ACTIVE.clear(); }
    @SubscribeEvent public static void clone(ClientPlayerNetworkEvent.Clone event) { ACTIVE.clear(); }
    @SubscribeEvent
    public static void hud(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !isStunned(mc.player) || mc.options.hideGui) return;
        State state = ACTIVE.get(mc.player.getUUID());
        var graphics = event.getGuiGraphics();
        graphics.drawCenteredString(mc.font, Component.translatable("combatprototype.stun.remaining", state.remaining),
                graphics.guiWidth() / 2, graphics.guiHeight() / 2 + 42, 0xFFAA55);
    }
    private ClientStunState() {}
}
