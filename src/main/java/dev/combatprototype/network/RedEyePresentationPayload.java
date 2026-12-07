package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

public record RedEyePresentationPayload(ResourceLocation dimension, int entityId, UUID entityUuid,
                                        boolean warning, int ticks, long expiresAt, Vec3 eyePosition) implements CustomPacketPayload {
    public static final Type<RedEyePresentationPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "red_eye_presentation"));
    public static Consumer<RedEyePresentationPayload> clientReceiver = ignored -> {};
    public static final StreamCodec<RegistryFriendlyByteBuf, RedEyePresentationPayload> CODEC = StreamCodec.of(
            (buf, state) -> {
                buf.writeResourceLocation(state.dimension);
                buf.writeVarInt(state.entityId);
                buf.writeUUID(state.entityUuid);
                buf.writeBoolean(state.warning);
                if (state.warning) {
                    buf.writeVarInt(state.ticks);
                    buf.writeVarLong(state.expiresAt);
                    buf.writeVec3(state.eyePosition);
                }
            }, buf -> {
                var dimension = buf.readResourceLocation();
                int entityId = buf.readVarInt();
                var entityUuid = buf.readUUID();
                return buf.readBoolean()
                        ? new RedEyePresentationPayload(dimension, entityId, entityUuid, true,
                                buf.readVarInt(), buf.readVarLong(), buf.readVec3())
                        : new RedEyePresentationPayload(dimension, entityId, entityUuid, false, 0, 0, Vec3.ZERO);
            });

    public int remainingTicks(long syncedGameTime) {
        if (!warning || ticks <= 0 || expiresAt <= syncedGameTime) return 0;
        return (int) Math.min(ticks, expiresAt - syncedGameTime);
    }

    @Override public Type<RedEyePresentationPayload> type() { return TYPE; }
}
