package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Acknowledges or ends the two-tick slash; late acknowledgements must not renew client prediction. */
public record SlashStatePayload(long token, ResourceLocation dimension, int remainingTicks, float yaw, double maximumDegrees) implements CustomPacketPayload {
    public static final Type<SlashStatePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "slash_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SlashStatePayload> CODEC = StreamCodec.of(
            (buf, value) -> { buf.writeLong(value.token); buf.writeResourceLocation(value.dimension); buf.writeInt(value.remainingTicks); buf.writeFloat(value.yaw); buf.writeDouble(value.maximumDegrees); },
            buf -> new SlashStatePayload(buf.readLong(), buf.readResourceLocation(), buf.readInt(), buf.readFloat(), buf.readDouble()));
    @Override public Type<SlashStatePayload> type() { return TYPE; }
}
