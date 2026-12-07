package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Completion is a signal only; the server independently checks inputs, events and health. */
public record InputValidationReplyPayload(long run, int scenario, boolean completed) implements CustomPacketPayload {
    public static final Type<InputValidationReplyPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "input_validation_reply"));
    public static final StreamCodec<RegistryFriendlyByteBuf, InputValidationReplyPayload> CODEC = StreamCodec.of(
            (b, v) -> { b.writeLong(v.run); b.writeInt(v.scenario); b.writeBoolean(v.completed); },
            b -> new InputValidationReplyPayload(b.readLong(), b.readInt(), b.readBoolean()));
    @Override public Type<InputValidationReplyPayload> type() { return TYPE; }
}
