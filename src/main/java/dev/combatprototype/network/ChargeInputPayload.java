package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** One token per physical press. The server validates elapsed time and samples the actor's state. */
public record ChargeInputPayload(long token, byte action, int targetId, long heldNanos, int directions) implements CustomPacketPayload {
    public static final byte START = 0, RELEASE = 1, CANCEL = 2, KEEP_ALIVE = 3, SWORD_TAP_START = 4, ADJUST = 5;
    public static final Type<ChargeInputPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "charge_input"));
    public ChargeInputPayload(long token, byte action, int targetId) { this(token, action, targetId, -1, 0); }
    public static final StreamCodec<RegistryFriendlyByteBuf, ChargeInputPayload> CODEC = StreamCodec.of(
            (buf, value) -> { buf.writeLong(value.token); buf.writeByte(value.action); buf.writeInt(value.targetId);
                buf.writeLong(value.heldNanos); buf.writeByte(value.directions); },
            buf -> {
                long token = buf.readLong();
                byte action = buf.readByte();
                int target = buf.readInt();
                long held = buf.readLong();
                return new ChargeInputPayload(token, action, target, action == START || action == SWORD_TAP_START ? 0 : held, buf.readUnsignedByte());
            });
    @Override public Type<ChargeInputPayload> type() { return TYPE; }
}
