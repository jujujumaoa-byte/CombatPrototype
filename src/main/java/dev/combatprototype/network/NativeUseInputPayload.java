package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Brackets the normal native packets for one target-directed use press. */
public record NativeUseInputPayload(long token, int action, int targetKind, long target, ParryInputPayload fallback,
                                    boolean axeFallback)
        implements CustomPacketPayload {
    public static final int BEGIN = 0, END = 1;
    public static final int BLOCK = 0, ENTITY = 1, AIR = 2;
    public static final Type<NativeUseInputPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "native_use_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NativeUseInputPayload> CODEC = StreamCodec.of(
            (buffer, input) -> {
                buffer.writeVarLong(input.token());
                buffer.writeByte(input.action());
                buffer.writeByte(input.targetKind());
                buffer.writeLong(input.target());
                buffer.writeBoolean(input.fallback() != null);
                if (input.fallback() != null) ParryInputPayload.CODEC.encode(buffer, input.fallback());
                buffer.writeBoolean(input.axeFallback());
            },
            buffer -> new NativeUseInputPayload(buffer.readVarLong(), buffer.readByte(), buffer.readByte(),
                    buffer.readLong(), buffer.readBoolean() ? ParryInputPayload.CODEC.decode(buffer) : null, buffer.readBoolean()));

    public NativeUseInputPayload(long token, int action, int targetKind, long target, ParryInputPayload fallback) {
        this(token, action, targetKind, target, fallback, false);
    }

    @Override public Type<NativeUseInputPayload> type() { return TYPE; }
}
