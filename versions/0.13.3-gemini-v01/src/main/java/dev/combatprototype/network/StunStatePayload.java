package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** UUID and dimension stop a delayed packet from affecting a recycled entity ID. */
public record StunStatePayload(int entityId, UUID entityUuid, ResourceLocation dimension, int remainingTicks, float yaw, float pitch, boolean held) implements CustomPacketPayload {
    public StunStatePayload(int entityId, UUID entityUuid, ResourceLocation dimension, int remainingTicks, float yaw, float pitch) {
        this(entityId, entityUuid, dimension, remainingTicks, yaw, pitch, false);
    }
    public static final Type<StunStatePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "stun_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, StunStatePayload> CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeInt(value.entityId); buf.writeUUID(value.entityUuid); buf.writeResourceLocation(value.dimension);
                buf.writeInt(value.remainingTicks); buf.writeFloat(value.yaw); buf.writeFloat(value.pitch); buf.writeBoolean(value.held);
            },
            buf -> new StunStatePayload(buf.readInt(), buf.readUUID(), buf.readResourceLocation(), buf.readInt(), buf.readFloat(), buf.readFloat(), buf.readBoolean()));
    @Override public Type<StunStatePayload> type() { return TYPE; }
}
