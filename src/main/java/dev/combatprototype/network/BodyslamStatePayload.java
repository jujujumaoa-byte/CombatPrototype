package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import dev.combatprototype.ultimate.BodyslamTimeline;
import dev.combatprototype.ultimate.BodyslamTimeline.Branch;
import dev.combatprototype.ultimate.BodyslamTimeline.Phase;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

public record BodyslamStatePayload(ResourceLocation dimension, UUID caster, UUID cast, int sequence, long token,
        BodyslamTimeline timing, Branch branch, Phase phase, long started, long phaseStarted, long sampleTick, Vec3 actorPos, Vec3 targetPos,
        Vec3 impact, float yaw, int targetId, UUID target, long postureEnds) implements CustomPacketPayload {
    public static final UUID NONE = new UUID(0, 0);
    public static final Type<BodyslamStatePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "bodyslam_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, BodyslamStatePayload> CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeResourceLocation(p.dimension); buf.writeUUID(p.caster); buf.writeUUID(p.cast);
                buf.writeVarInt(p.sequence); buf.writeVarLong(p.token); buf.writeEnum(p.timing); buf.writeEnum(p.branch); buf.writeEnum(p.phase);
                buf.writeVarLong(p.started); buf.writeVarLong(p.phaseStarted); buf.writeVarLong(p.sampleTick);
                writePosition(buf, p.actorPos); writePosition(buf, p.targetPos); writePosition(buf, p.impact); buf.writeFloat(p.yaw);
                buf.writeVarInt(p.targetId); buf.writeUUID(p.target); buf.writeVarLong(p.postureEnds);
            }, buf -> new BodyslamStatePayload(buf.readResourceLocation(), buf.readUUID(), buf.readUUID(), buf.readVarInt(),
                    buf.readVarLong(), buf.readEnum(BodyslamTimeline.class), buf.readEnum(Branch.class), buf.readEnum(Phase.class), buf.readVarLong(),
                    buf.readVarLong(), buf.readVarLong(), readPosition(buf), readPosition(buf), readPosition(buf), buf.readFloat(),
                    buf.readVarInt(), buf.readUUID(), buf.readVarLong()));
    private static void writePosition(RegistryFriendlyByteBuf buf, Vec3 position) {
        buf.writeDouble(position.x); buf.writeDouble(position.y); buf.writeDouble(position.z);
    }
    private static Vec3 readPosition(RegistryFriendlyByteBuf buf) {
        return new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
    }
    public long impactTick() { return started + timing.impact(branch); }
    @Override public Type<BodyslamStatePayload> type() { return TYPE; }
}
