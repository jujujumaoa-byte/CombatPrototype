package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

public record PerfectDodgePresentationPayload(ResourceLocation dimension, int entityId, UUID entityUuid,
                                              long windowStarted, Vec3 position, float yaw) implements CustomPacketPayload {
    public static final Type<PerfectDodgePresentationPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "perfect_dodge_presentation"));
    public static Consumer<PerfectDodgePresentationPayload> clientReceiver = ignored -> {};
    public static final StreamCodec<RegistryFriendlyByteBuf, PerfectDodgePresentationPayload> CODEC = StreamCodec.of(
            (buf, state) -> {
                buf.writeResourceLocation(state.dimension);
                buf.writeVarInt(state.entityId);
                buf.writeUUID(state.entityUuid);
                buf.writeVarLong(state.windowStarted);
                buf.writeDouble(state.position.x);
                buf.writeDouble(state.position.y);
                buf.writeDouble(state.position.z);
                buf.writeFloat(state.yaw);
            }, buf -> new PerfectDodgePresentationPayload(buf.readResourceLocation(), buf.readVarInt(), buf.readUUID(),
                    buf.readVarLong(), new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()), buf.readFloat()));

    @Override public Type<PerfectDodgePresentationPayload> type() { return TYPE; }
}
