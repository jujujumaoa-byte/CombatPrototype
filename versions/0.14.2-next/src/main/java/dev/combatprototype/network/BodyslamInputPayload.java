package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Same four edge types as Dimension Cut, on its own optional channel. */
public record BodyslamInputPayload(DimensionCutInputPayload edge) implements CustomPacketPayload {
    public static final Type<BodyslamInputPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "bodyslam_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf, BodyslamInputPayload> CODEC = StreamCodec.of(
            (buf, p) -> DimensionCutInputPayload.CODEC.encode(buf, p.edge),
            buf -> new BodyslamInputPayload(DimensionCutInputPayload.CODEC.decode(buf)));
    @Override public Type<BodyslamInputPayload> type() { return TYPE; }
}
