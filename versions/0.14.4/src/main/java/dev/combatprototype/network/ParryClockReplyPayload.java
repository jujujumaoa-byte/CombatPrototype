package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Echoes the exact server tick paired with the one-use nonce; the client does not invent a clock. */
public record ParryClockReplyPayload(long epoch, long nonce, long echoedServerTick) implements CustomPacketPayload {
    public static final Type<ParryClockReplyPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "parry_clock_reply"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ParryClockReplyPayload> CODEC = StreamCodec.of(
            (buf, value) -> { buf.writeLong(value.epoch); buf.writeLong(value.nonce); buf.writeLong(value.echoedServerTick); },
            buf -> new ParryClockReplyPayload(buf.readLong(), buf.readLong(), buf.readLong()));
    @Override public Type<ParryClockReplyPayload> type() { return TYPE; }
}
