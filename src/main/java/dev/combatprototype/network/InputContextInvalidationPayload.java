package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record InputContextInvalidationPayload(long boundary, boolean blocked) implements CustomPacketPayload {
    public static final Type<InputContextInvalidationPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "input_context_invalidation"));
    public static final StreamCodec<RegistryFriendlyByteBuf, InputContextInvalidationPayload> CODEC = StreamCodec.of(
            (buffer, input) -> {
                buffer.writeVarLong(input.boundary());
                buffer.writeBoolean(input.blocked());
            },
            buffer -> new InputContextInvalidationPayload(buffer.readVarLong(), buffer.readBoolean()));

    @Override public Type<InputContextInvalidationPayload> type() { return TYPE; }
}
