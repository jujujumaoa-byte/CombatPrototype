package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** A settled empty ordinary swing. Lets the local movement controller resume pursuit, never an attack. */
public record MissRecoveryPayload(ResourceLocation dimension, long token) implements CustomPacketPayload {
    public static final Type<MissRecoveryPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID,"miss_recovery"));
    public static final StreamCodec<RegistryFriendlyByteBuf,MissRecoveryPayload> CODEC = StreamCodec.of(
        (b,p)->{ b.writeResourceLocation(p.dimension); b.writeVarLong(p.token); }, b->new MissRecoveryPayload(b.readResourceLocation(),b.readVarLong()));
    public static Consumer<MissRecoveryPayload> receiver=ignored->{};
    @Override public Type<MissRecoveryPayload> type(){return TYPE;}
}
