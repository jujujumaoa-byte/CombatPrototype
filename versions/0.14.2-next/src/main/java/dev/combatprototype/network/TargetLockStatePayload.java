package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record TargetLockStatePayload(long sequence, ResourceLocation dimension, int playerId, int targetId,
                                     UUID target, boolean playerTarget, boolean cameraAllowed) implements CustomPacketPayload {
    public static final Type<TargetLockStatePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "target_lock_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, TargetLockStatePayload> CODEC = StreamCodec.of(
            (b, p) -> {
                b.writeVarLong(p.sequence); b.writeResourceLocation(p.dimension); b.writeVarInt(p.playerId); b.writeVarInt(p.targetId);
                if (p.targetId >= 0) b.writeUUID(p.target).writeBoolean(p.playerTarget).writeBoolean(p.cameraAllowed);
            }, b -> {
                long sequence = b.readVarLong(); ResourceLocation dimension = b.readResourceLocation();
                int player = b.readVarInt(), id = b.readVarInt();
                return new TargetLockStatePayload(sequence, dimension, player, id, id < 0 ? null : b.readUUID(),
                        id >= 0 && b.readBoolean(), id >= 0 && b.readBoolean());
            });
    @Override public Type<TargetLockStatePayload> type() { return TYPE; }
}
