package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Identity and dimension prevent a delayed freeze/thaw from locking a recycled entity ID. */
public record FreezeStatePayload(int entityId, UUID entityUuid, ResourceLocation dimension, boolean frozen,
                                 double x, double y, double z, float yaw, float pitch,
                                 int tickCount, float bodyYaw, float headYaw) implements CustomPacketPayload {
    public static final Type<FreezeStatePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "freeze_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, FreezeStatePayload> CODEC = StreamCodec.of(
            (buf, v) -> { buf.writeInt(v.entityId); buf.writeUUID(v.entityUuid); buf.writeResourceLocation(v.dimension); buf.writeBoolean(v.frozen);
                buf.writeDouble(v.x); buf.writeDouble(v.y); buf.writeDouble(v.z); buf.writeFloat(v.yaw); buf.writeFloat(v.pitch);
                buf.writeInt(v.tickCount); buf.writeFloat(v.bodyYaw); buf.writeFloat(v.headYaw); },
            buf -> new FreezeStatePayload(buf.readInt(), buf.readUUID(), buf.readResourceLocation(), buf.readBoolean(),
                    buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readFloat(), buf.readFloat(),
                    buf.readInt(), buf.readFloat(), buf.readFloat()));
    @Override public Type<FreezeStatePayload> type() { return TYPE; }
}
