package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record AttackWindupStatePayload(ResourceLocation dimension, byte phase) implements CustomPacketPayload {
    public static final byte IDLE = 0, CANCELABLE = 1, COMMITTED = 2, PROTOTYPE = 3;
    public static final Type<AttackWindupStatePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "attack_windup"));
    public static final StreamCodec<RegistryFriendlyByteBuf, AttackWindupStatePayload> CODEC = StreamCodec.of(
            (buf, payload) -> { buf.writeResourceLocation(payload.dimension); buf.writeByte(payload.phase); },
            buf -> new AttackWindupStatePayload(buf.readResourceLocation(), buf.readByte()));
    @Override public Type<AttackWindupStatePayload> type() { return TYPE; }
}
