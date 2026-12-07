package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Sent only to the caster and the players selected by the server for the opening shot. */
public record BodyslamFocusPayload(ResourceLocation dimension, UUID caster, UUID scene, Vec3 origin, float yaw,
                                   long started, boolean active) implements CustomPacketPayload {
    public static final Type<BodyslamFocusPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "bodyslam_focus"));
    public static final StreamCodec<RegistryFriendlyByteBuf, BodyslamFocusPayload> CODEC = StreamCodec.of((buf, scene) -> {
        buf.writeResourceLocation(scene.dimension);
        buf.writeUUID(scene.caster);
        buf.writeUUID(scene.scene);
        buf.writeDouble(scene.origin.x);
        buf.writeDouble(scene.origin.y);
        buf.writeDouble(scene.origin.z);
        buf.writeFloat(scene.yaw);
        buf.writeVarLong(scene.started);
        buf.writeBoolean(scene.active);
    }, buf -> new BodyslamFocusPayload(buf.readResourceLocation(), buf.readUUID(), buf.readUUID(),
            new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()), buf.readFloat(), buf.readVarLong(), buf.readBoolean()));

    @Override public Type<BodyslamFocusPayload> type() { return TYPE; }
}
