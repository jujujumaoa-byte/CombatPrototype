package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** One token per physical press. Timings are measured on the server in stage 1. */
public record ChargeInputPayload(long token, byte action, int targetId) implements CustomPacketPayload {
    public static final byte START = 0, RELEASE = 1, CANCEL = 2, KEEP_ALIVE = 3, SWORD_TAP_START = 4;
    public static final Type<ChargeInputPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "charge_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ChargeInputPayload> CODEC = StreamCodec.of(
            (buf, value) -> { buf.writeLong(value.token); buf.writeByte(value.action); buf.writeInt(value.targetId); },
            buf -> new ChargeInputPayload(buf.readLong(), buf.readByte(), buf.readInt()));
    @Override public Type<ChargeInputPayload> type() { return TYPE; }
}
