package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Sneak edges and heartbeats. Branch, targets, damage and release time stay server-owned. */
public record DimensionCutInputPayload(long token, byte action, long clockEpoch, long clientTick) implements CustomPacketPayload {
    public static final byte START = 0, RELEASE = 1, CANCEL = 2, KEEP_ALIVE = 3;
    public static final Type<DimensionCutInputPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "dimension_cut_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DimensionCutInputPayload> CODEC = StreamCodec.of(
            (buffer, value) -> {
                buffer.writeLong(value.token);
                buffer.writeByte(value.action);
                buffer.writeLong(value.clockEpoch);
                buffer.writeLong(value.clientTick);
            }, buffer -> new DimensionCutInputPayload(buffer.readLong(), buffer.readByte(), buffer.readLong(), buffer.readLong()));

    @Override public Type<DimensionCutInputPayload> type() { return TYPE; }
}
