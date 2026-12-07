package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.AimGeometry;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record TargetLockInputPayload(long sequence, ResourceLocation dimension, int playerId, int targetId,
                                     UUID target, AimGeometry.View view) implements CustomPacketPayload {
    public static final Type<TargetLockInputPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "target_lock_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf, TargetLockInputPayload> CODEC = StreamCodec.of(
            (b, p) -> {
                b.writeVarLong(p.sequence); b.writeResourceLocation(p.dimension); b.writeVarInt(p.playerId); b.writeVarInt(p.targetId);
                if (p.targetId >= 0) { b.writeUUID(p.target); CombatAimInputPayload.writeView(b, p.view); }
            }, b -> {
                long sequence = b.readVarLong(); ResourceLocation dimension = b.readResourceLocation();
                int player = b.readVarInt(), id = b.readVarInt();
                return new TargetLockInputPayload(sequence, dimension, player, id, id < 0 ? null : b.readUUID(),
                        id < 0 ? null : CombatAimInputPayload.readView(b));
            });
    @Override public Type<TargetLockInputPayload> type() { return TYPE; }
}
