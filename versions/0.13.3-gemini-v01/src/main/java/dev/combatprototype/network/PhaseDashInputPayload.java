package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Isolated from ordinary attack/charge packets, so a delayed phase edge cannot swing a fist. */
public record PhaseDashInputPayload(long token, byte action, long clockEpoch, long clientTick) implements CustomPacketPayload {
    public static final byte PRESS = 0, RELEASE = 1, CANCEL = 2;
    public static final Type<PhaseDashInputPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "phase_dash_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PhaseDashInputPayload> CODEC = StreamCodec.of(
            (buf, edge) -> { buf.writeLong(edge.token); buf.writeByte(edge.action); buf.writeLong(edge.clockEpoch); buf.writeLong(edge.clientTick); },
            buf -> new PhaseDashInputPayload(buf.readLong(), buf.readByte(), buf.readLong(), buf.readLong()));
    @Override public Type<PhaseDashInputPayload> type() { return TYPE; }
}
