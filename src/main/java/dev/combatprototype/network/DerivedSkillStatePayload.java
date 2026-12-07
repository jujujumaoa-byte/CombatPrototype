package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Optional playback and visibility snapshot. No gameplay inputs or targets are accepted from it. */
public record DerivedSkillStatePayload(byte skill, boolean active, UUID instance, UUID subject, ResourceLocation dimension,
                                       Vec3 center, int radius, long started, long ends) implements CustomPacketPayload {
    public static final byte SUSANOO_GRAB = 0, SUSANOO_GUARD = 1, GARDEN = 2, FREE_LOOK = 3, SUSANOO_GUARD_FADE = 4, PHASE_COLLISION = 5;
    public static final byte SUSANOO_ARM_EXTEND = 6, SUSANOO_ARM_RETRACT = 7;
    public static final byte GARDEN_CONTESTANT = 8;
    public static final int ARM_EXTEND_TICKS = 6, ARM_RETRACT_TICKS = 8, ARM_FADE_TICKS = 6;
    public static final Type<DerivedSkillStatePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "derived_skill_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DerivedSkillStatePayload> CODEC = StreamCodec.of(
            (b, p) -> {
                b.writeByte(p.skill); b.writeBoolean(p.active); b.writeUUID(p.instance); b.writeUUID(p.subject);
                b.writeResourceLocation(p.dimension); b.writeDouble(p.center.x); b.writeDouble(p.center.y); b.writeDouble(p.center.z);
                b.writeVarInt(p.radius); b.writeVarLong(p.started); b.writeVarLong(p.ends);
            },
            b -> new DerivedSkillStatePayload(b.readByte(), b.readBoolean(), b.readUUID(), b.readUUID(),
                    b.readResourceLocation(), new Vec3(b.readDouble(), b.readDouble(), b.readDouble()),
                    b.readVarInt(), b.readVarLong(), b.readVarLong()));
    /** The existing integer carries the tracked entity ID for a grab, and the radius for a garden. */
    public int grabTargetId() { return skill == SUSANOO_GRAB ? radius : 0; }

    @Override public Type<DerivedSkillStatePayload> type() { return TYPE; }
}
