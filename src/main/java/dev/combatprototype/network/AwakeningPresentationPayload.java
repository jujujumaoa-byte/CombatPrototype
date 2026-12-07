package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record AwakeningPresentationPayload(ResourceLocation dimension, long generation, byte phase,
                                           byte situation) implements CustomPacketPayload {
    public static final byte END = 0, START = 1, RESCUE = 2;
    public static final byte SETBACKS = 0, NEAR_DEATH = 1, LONG_FIGHT = 2, RARE_NEAR_DEATH = 3;
    public static final Type<AwakeningPresentationPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "awakening_presentation"));
    public static Consumer<AwakeningPresentationPayload> clientReceiver = ignored -> {};
    public static final StreamCodec<RegistryFriendlyByteBuf, AwakeningPresentationPayload> CODEC = StreamCodec.of(
            (buf, state) -> {
                buf.writeResourceLocation(state.dimension);
                buf.writeVarLong(state.generation);
                buf.writeByte(state.phase);
                buf.writeByte(state.situation);
            }, buf -> new AwakeningPresentationPayload(buf.readResourceLocation(), buf.readVarLong(),
                    buf.readByte(), buf.readByte()));

    @Override public Type<AwakeningPresentationPayload> type() { return TYPE; }
}
