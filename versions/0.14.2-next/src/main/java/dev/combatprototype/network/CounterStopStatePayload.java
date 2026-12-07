package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Optional feedback. Existing parry packet and action tokens stay compatible. */
public record CounterStopStatePayload(ResourceLocation dimension, byte stage, int windowTicks,
                                      int cooldownTicks, boolean clocksPaused) implements CustomPacketPayload {
    public static final byte NONE = 0, OFFERED = 1, WINDOW = 2, FAILED = 3;
    public static final Type<CounterStopStatePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "counter_stop_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CounterStopStatePayload> CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeResourceLocation(value.dimension);
                buf.writeByte(value.stage);
                buf.writeVarInt(value.windowTicks);
                buf.writeVarInt(value.cooldownTicks);
                buf.writeBoolean(value.clocksPaused);
            },
            buf -> new CounterStopStatePayload(buf.readResourceLocation(), buf.readByte(), buf.readVarInt(), buf.readVarInt(), buf.readBoolean()));
    @Override public Type<CounterStopStatePayload> type() { return TYPE; }
}
