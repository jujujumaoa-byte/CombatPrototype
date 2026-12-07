package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Accepted action pose for clients tracking the actor. An end frame only releases its own pose. */
public record CombatFacingPayload(UUID actor, ResourceLocation dimension, long revision, long start, long end,
                                  float yaw, float pitch) implements CustomPacketPayload {
    public static final Type<CombatFacingPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "combat_facing"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CombatFacingPayload> CODEC = StreamCodec.of(
            (b, p) -> b.writeUUID(p.actor).writeResourceLocation(p.dimension).writeVarLong(p.revision).writeVarLong(p.start)
                    .writeVarLong(p.end).writeFloat(p.yaw).writeFloat(p.pitch),
            b -> new CombatFacingPayload(b.readUUID(), b.readResourceLocation(), b.readVarLong(), b.readVarLong(), b.readVarLong(),
                    b.readFloat(), b.readFloat()));
    @Override public Type<CombatFacingPayload> type() { return TYPE; }
}
