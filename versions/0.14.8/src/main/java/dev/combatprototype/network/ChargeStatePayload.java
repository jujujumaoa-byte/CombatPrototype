package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record ChargeStatePayload(long token, int kind, int ticks, int requiredTicks, boolean swordTap) implements CustomPacketPayload {
    public ChargeStatePayload(long token, int kind, int ticks, int requiredTicks) {
        this(token, kind, ticks, requiredTicks, false);
    }
    /** The same wire flag also acknowledges a native item press during time stop. */
    public boolean ordinaryPress() { return swordTap; }
    public static final Type<ChargeStatePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "charge_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ChargeStatePayload> CODEC = StreamCodec.of(
            (buf, value) -> { buf.writeLong(value.token); buf.writeInt(value.kind); buf.writeInt(value.ticks); buf.writeInt(value.requiredTicks); buf.writeBoolean(value.swordTap); },
            buf -> new ChargeStatePayload(buf.readLong(), buf.readInt(), buf.readInt(), buf.readInt(), buf.readBoolean()));
    @Override public Type<ChargeStatePayload> type() { return TYPE; }
}
