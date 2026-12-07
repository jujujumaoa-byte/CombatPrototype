package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** Server snapshots for the optional presentation mod. This channel accepts no gameplay input. */
public record DomainVisualPayload(UUID instance, UUID caster, ResourceLocation dimension, Phase phase,
                                  Vec3 center, int radius, UUID actor, int entityId, Vec3 focus,
                                  long started, long ends, float progress) implements CustomPacketPayload {
    public enum Phase {
        VOID_WINDUP, VOID_EXPAND, VOID_CANCEL, VOID_TARGET, VOID_TARGET_END,
        GARDEN_BUILD, GARDEN_ACTIVE, GARDEN_ABORT, GARDEN_END, FORGET
    }

    public static final Type<DomainVisualPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "domain_visual"));
    public static Consumer<DomainVisualPayload> clientReceiver = ignored -> {};
    public static final StreamCodec<RegistryFriendlyByteBuf, DomainVisualPayload> CODEC = StreamCodec.of((buf, state) -> {
        buf.writeUUID(state.instance);
        buf.writeUUID(state.caster);
        buf.writeResourceLocation(state.dimension);
        buf.writeEnum(state.phase);
        vector(buf, state.center);
        buf.writeVarInt(state.radius);
        buf.writeUUID(state.actor);
        buf.writeVarInt(state.entityId);
        vector(buf, state.focus);
        buf.writeVarLong(state.started);
        buf.writeVarLong(state.ends);
        buf.writeFloat(state.progress);
    }, buf -> new DomainVisualPayload(buf.readUUID(), buf.readUUID(), buf.readResourceLocation(),
            buf.readEnum(Phase.class), vector(buf), buf.readVarInt(), buf.readUUID(), buf.readVarInt(), vector(buf),
            buf.readVarLong(), buf.readVarLong(), buf.readFloat()));

    private static void vector(RegistryFriendlyByteBuf buf, Vec3 point) {
        buf.writeDouble(point.x);
        buf.writeDouble(point.y);
        buf.writeDouble(point.z);
    }

    private static Vec3 vector(RegistryFriendlyByteBuf buf) {
        return new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
    }

    public static void send(ServerPlayer viewer, DomainVisualPayload state) {
        if (viewer.connection != null && viewer.connection.getConnection().channel() != null
                && viewer.connection.hasChannel(TYPE)) PacketDistributor.sendToPlayer(viewer, state);
    }

    @Override public Type<DomainVisualPayload> type() { return TYPE; }
}
