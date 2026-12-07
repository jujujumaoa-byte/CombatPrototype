package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Effect wire IDs are explicit, independent of any implementation enum ordinal. */
public record ParryStatePayload(long token, ResourceLocation dimension, byte state, byte outcome, int remainingTicks,
                                int microCooldownTicks, int microProtectionTicks) implements CustomPacketPayload {
    public ParryStatePayload(long token, ResourceLocation dimension, byte state, byte outcome, int remainingTicks) {
        this(token, dimension, state, outcome, remainingTicks, 0, 0);
    }
    public static final byte IDLE = 0, WINDOW = 1, EFFECT = 2, COOLDOWN = 3;
    public static final byte NONE = 0, TIME_STOP = 1, PHASE = 2, DODGE = 3, ORDINARY_PHASE = 4;
    public static final Type<ParryStatePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "parry_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ParryStatePayload> CODEC = StreamCodec.of(
            (buf, value) -> { buf.writeLong(value.token); buf.writeResourceLocation(value.dimension); buf.writeByte(value.state); buf.writeByte(value.outcome); buf.writeInt(value.remainingTicks); buf.writeInt(value.microCooldownTicks); buf.writeInt(value.microProtectionTicks); },
            buf -> new ParryStatePayload(buf.readLong(), buf.readResourceLocation(), buf.readByte(), buf.readByte(), buf.readInt(), buf.readInt(), buf.readInt()));
    @Override public Type<ParryStatePayload> type() { return TYPE; }
}
