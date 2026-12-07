package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** The last received server-tick beacon is usable for history only with its measured connection epoch. */
public record ParryInputPayload(long token, byte action, long clientGameTick, long clockEpoch,
                                float forwardInput, float leftInput) implements CustomPacketPayload {
    public ParryInputPayload(long token, byte action, long clientGameTick, long clockEpoch) {
        this(token, action, clientGameTick, clockEpoch, 0, 0);
    }
    public ParryInputPayload(long token, byte action, long clientGameTick) { this(token, action, clientGameTick, 0); }
    // A press observed during cooldown must never turn into a new parry when a perfect dodge clears it in flight.
    public static final byte PRESS = 0, CANCEL = 1, COOLDOWN_PRESS = 2;
    public static final Type<ParryInputPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "parry_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ParryInputPayload> CODEC = StreamCodec.of(
            (buf, value) -> { buf.writeLong(value.token); buf.writeByte(value.action); buf.writeLong(value.clientGameTick); buf.writeLong(value.clockEpoch); buf.writeFloat(value.forwardInput); buf.writeFloat(value.leftInput); },
            buf -> new ParryInputPayload(buf.readLong(), buf.readByte(), buf.readLong(), buf.readLong(), buf.readFloat(), buf.readFloat()));
    @Override public Type<ParryInputPayload> type() { return TYPE; }
}
