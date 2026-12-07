package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Display-only milestone. cameraAudience is granted only to the release-time audience snapshot. */
public record DimensionCutStatePayload(UUID instanceId, int ownerId, UUID ownerUuid, ResourceLocation dimension,
        UUID timeStopSource, long token, int sequence, byte stage, byte branch, long sessionStartTick, long startTick,
        int elapsedTicks, int durationTicks, Vec3 origin, float yaw, float pitch, float radius, float baseDamage,
        boolean cameraAudience, String orbitSpecId, String reason) implements CustomPacketPayload {
    public static final byte CHARGE_START = 0, CHARGE_PROGRESS = 1, CHARGE_FULL = 2, CHARGE_CANCEL = 3,
            CUT_START = 4, CUT_RESOLVE = 5, CUT_END = 6, CAMERA_STOP = 7;
    public static final byte NONE = 0, NORMAL = 1, PERFECT = 2;
    public static final UUID NO_INSTANCE = new UUID(0, 0);
    public static final String ORBIT_SPEC = "dimension_cut_orbit_v1";
    public static final Type<DimensionCutStatePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "dimension_cut_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DimensionCutStatePayload> CODEC = StreamCodec.of(
            (buffer, value) -> {
                buffer.writeUUID(value.instanceId);
                buffer.writeInt(value.ownerId);
                buffer.writeUUID(value.ownerUuid);
                buffer.writeResourceLocation(value.dimension);
                buffer.writeUUID(value.timeStopSource);
                buffer.writeLong(value.token);
                buffer.writeVarInt(value.sequence);
                buffer.writeByte(value.stage);
                buffer.writeByte(value.branch);
                buffer.writeLong(value.sessionStartTick);
                buffer.writeLong(value.startTick);
                buffer.writeVarInt(value.elapsedTicks);
                buffer.writeVarInt(value.durationTicks);
                buffer.writeDouble(value.origin.x);
                buffer.writeDouble(value.origin.y);
                buffer.writeDouble(value.origin.z);
                buffer.writeFloat(value.yaw);
                buffer.writeFloat(value.pitch);
                buffer.writeFloat(value.radius);
                buffer.writeFloat(value.baseDamage);
                buffer.writeBoolean(value.cameraAudience);
                buffer.writeUtf(value.orbitSpecId, 64);
                buffer.writeUtf(value.reason, 64);
            }, buffer -> new DimensionCutStatePayload(buffer.readUUID(), buffer.readInt(), buffer.readUUID(),
                    buffer.readResourceLocation(), buffer.readUUID(), buffer.readLong(), buffer.readVarInt(),
                    buffer.readByte(), buffer.readByte(), buffer.readLong(), buffer.readLong(), buffer.readVarInt(),
                    buffer.readVarInt(), new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble()),
                    buffer.readFloat(), buffer.readFloat(), buffer.readFloat(), buffer.readFloat(), buffer.readBoolean(),
                    buffer.readUtf(64), buffer.readUtf(64)));

    public boolean finite() {
        return Double.isFinite(origin.x) && Double.isFinite(origin.y) && Double.isFinite(origin.z)
                && Float.isFinite(yaw) && Float.isFinite(pitch) && Math.abs(pitch) <= 90
                && Float.isFinite(radius) && radius == 6 && Float.isFinite(baseDamage)
                && branch >= NONE && branch <= PERFECT && baseDamage >= 0
                && (branch != NONE || baseDamage == 0);
    }

    @Override public Type<DimensionCutStatePayload> type() { return TYPE; }
}
