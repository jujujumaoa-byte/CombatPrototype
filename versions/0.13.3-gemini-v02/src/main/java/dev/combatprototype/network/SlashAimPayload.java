package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Each effective mouse turn, including reversals, belongs to one released charge token. */
public record SlashAimPayload(long token, int sequence, float yaw, double consumedDegrees) implements CustomPacketPayload {
    public static final Type<SlashAimPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "slash_aim"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SlashAimPayload> CODEC = StreamCodec.of(
            (buf, value) -> { buf.writeLong(value.token); buf.writeInt(value.sequence); buf.writeFloat(value.yaw); buf.writeDouble(value.consumedDegrees); },
            buf -> new SlashAimPayload(buf.readLong(), buf.readInt(), buf.readFloat(), buf.readDouble()));
    @Override public Type<SlashAimPayload> type() { return TYPE; }
}
