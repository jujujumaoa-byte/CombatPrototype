package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Bounded milestone snapshot for input gates and future render integrations; no per-tick large data. */
public record GrabStatePayload(int actorId, UUID actorUuid, int targetId, UUID targetUuid, ResourceLocation dimension,
                               long token, long startedTick, byte stage, int hitIndex, String reason) implements CustomPacketPayload {
    public static final Type<GrabStatePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "grab_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, GrabStatePayload> CODEC = StreamCodec.of(
            (b, v) -> {
                b.writeInt(v.actorId); b.writeUUID(v.actorUuid); b.writeInt(v.targetId); b.writeUUID(v.targetUuid);
                b.writeResourceLocation(v.dimension); b.writeLong(v.token); b.writeLong(v.startedTick);
                b.writeByte(v.stage); b.writeVarInt(v.hitIndex); b.writeUtf(v.reason, 64);
            }, b -> new GrabStatePayload(b.readInt(), b.readUUID(), b.readInt(), b.readUUID(), b.readResourceLocation(),
                    b.readLong(), b.readLong(), b.readByte(), b.readVarInt(), b.readUtf(64)));
    @Override public Type<GrabStatePayload> type() { return TYPE; }
}
