package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server-owned epoch and one-use nonce; dimension prevents stale-world replies. */
public record ParryClockProbePayload(long epoch, long nonce, long serverTick, ResourceLocation dimension) implements CustomPacketPayload {
    public static final Type<ParryClockProbePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "parry_clock_probe"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ParryClockProbePayload> CODEC = StreamCodec.of(
            (buf, value) -> { buf.writeLong(value.epoch); buf.writeLong(value.nonce); buf.writeLong(value.serverTick); buf.writeResourceLocation(value.dimension); },
            buf -> new ParryClockProbePayload(buf.readLong(), buf.readLong(), buf.readLong(), buf.readResourceLocation()));
    @Override public Type<ParryClockProbePayload> type() { return TYPE; }
}
