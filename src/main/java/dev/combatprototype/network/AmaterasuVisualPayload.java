package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** Optional, server-to-client cues. The gameplay path owns timing and damage. */
public record AmaterasuVisualPayload(UUID cast, ResourceLocation dimension, UUID target, int entityId,
                                    Phase phase, int duration, Vec3 feet, float width, float height)
        implements CustomPacketPayload {
    public enum Phase { CHARGE, IGNITE, ABORT }

    public static final Type<AmaterasuVisualPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "amaterasu_visual"));
    public static Consumer<AmaterasuVisualPayload> clientReceiver = ignored -> {};
    public static final StreamCodec<RegistryFriendlyByteBuf, AmaterasuVisualPayload> CODEC = StreamCodec.of((buf, cue) -> {
        buf.writeUUID(cue.cast);
        buf.writeResourceLocation(cue.dimension);
        buf.writeUUID(cue.target);
        buf.writeVarInt(cue.entityId);
        buf.writeEnum(cue.phase);
        buf.writeVarInt(cue.duration);
        buf.writeDouble(cue.feet.x);
        buf.writeDouble(cue.feet.y);
        buf.writeDouble(cue.feet.z);
        buf.writeFloat(cue.width);
        buf.writeFloat(cue.height);
    }, buf -> new AmaterasuVisualPayload(buf.readUUID(), buf.readResourceLocation(), buf.readUUID(),
            buf.readVarInt(), buf.readEnum(Phase.class), buf.readVarInt(),
            new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()), buf.readFloat(), buf.readFloat()));

    public void sendNearby(ServerLevel level, ServerPlayer caster) {
        if (caster.level() == level) send(caster);
        for (var viewer : level.players()) {
            if (viewer != caster && viewer.distanceToSqr(feet) <= 64 * 64) send(viewer);
        }
    }

    private void send(ServerPlayer viewer) {
        if (viewer.connection != null && viewer.connection.getConnection().channel() != null
                && viewer.connection.hasChannel(TYPE)) PacketDistributor.sendToPlayer(viewer, this);
    }

    @Override public Type<AmaterasuVisualPayload> type() { return TYPE; }
}
