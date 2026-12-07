package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record UltimateCooldownPayload(ResourceLocation dimension, long dimensionCut, long bodyslam) implements CustomPacketPayload {
    public static final Type<UltimateCooldownPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "ultimate_cooldowns"));
    public static final StreamCodec<RegistryFriendlyByteBuf, UltimateCooldownPayload> CODEC = StreamCodec.of(
            (buf, p) -> { buf.writeResourceLocation(p.dimension); buf.writeVarLong(p.dimensionCut); buf.writeVarLong(p.bodyslam); },
            buf -> new UltimateCooldownPayload(buf.readResourceLocation(), buf.readVarLong(), buf.readVarLong()));
    @Override public Type<UltimateCooldownPayload> type() { return TYPE; }
}
