package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record AxeDefenseInputPayload(long sequence, byte action) implements CustomPacketPayload {
    public static final byte PRESS = 0, RELEASE = 1, CANCEL = 2, AIR_SWING = 3;
    public static final Type<AxeDefenseInputPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "axe_defense_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf, AxeDefenseInputPayload> CODEC = StreamCodec.of(
            (buf, edge) -> { buf.writeVarLong(edge.sequence); buf.writeByte(edge.action); },
            buf -> new AxeDefenseInputPayload(buf.readVarLong(), buf.readByte()));

    @Override public Type<AxeDefenseInputPayload> type() { return TYPE; }
}
