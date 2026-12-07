package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.AimGeometry;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Optional wrapper. Original input codecs and tokens still own every action and its timing. */
public record CombatAimInputPayload(long sequence, ResourceLocation dimension, int playerId, AimGeometry.View view,
                                    CustomPacketPayload input) implements CustomPacketPayload {
    public static final Type<CombatAimInputPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "aim_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CombatAimInputPayload> CODEC = StreamCodec.of(
            CombatAimInputPayload::write, CombatAimInputPayload::read);

    private static void write(RegistryFriendlyByteBuf buffer, CombatAimInputPayload data) {
        buffer.writeVarLong(data.sequence);
        buffer.writeResourceLocation(data.dimension);
        buffer.writeVarInt(data.playerId);
        writeView(buffer, data.view);
        switch (data.input) {
            case ChargeInputPayload input -> { buffer.writeByte(0); ChargeInputPayload.CODEC.encode(buffer, input); }
            case DerivedSkillInputPayload input -> { buffer.writeByte(1); DerivedSkillInputPayload.CODEC.encode(buffer, input); }
            case PhaseDashInputPayload input -> { buffer.writeByte(2); PhaseDashInputPayload.CODEC.encode(buffer, input); }
            case FinisherInputPayload input -> { buffer.writeByte(3); FinisherInputPayload.CODEC.encode(buffer, input); }
            case DimensionCutInputPayload input -> { buffer.writeByte(4); DimensionCutInputPayload.CODEC.encode(buffer, input); }
            case BodyslamInputPayload input -> { buffer.writeByte(5); BodyslamInputPayload.CODEC.encode(buffer, input); }
            case SlashAimPayload input -> { buffer.writeByte(6); SlashAimPayload.CODEC.encode(buffer, input); }
            default -> throw new IllegalArgumentException("Unsupported aimed input " + data.input.type());
        }
    }

    private static CombatAimInputPayload read(RegistryFriendlyByteBuf buffer) {
        long sequence = buffer.readVarLong();
        ResourceLocation dimension = buffer.readResourceLocation();
        int player = buffer.readVarInt();
        AimGeometry.View view = readView(buffer);
        CustomPacketPayload input = switch (buffer.readUnsignedByte()) {
            case 0 -> ChargeInputPayload.CODEC.decode(buffer);
            case 1 -> DerivedSkillInputPayload.CODEC.decode(buffer);
            case 2 -> PhaseDashInputPayload.CODEC.decode(buffer);
            case 3 -> FinisherInputPayload.CODEC.decode(buffer);
            case 4 -> DimensionCutInputPayload.CODEC.decode(buffer);
            case 5 -> BodyslamInputPayload.CODEC.decode(buffer);
            case 6 -> SlashAimPayload.CODEC.decode(buffer);
            default -> throw new DecoderException("Unknown combat aim input type");
        };
        return new CombatAimInputPayload(sequence, dimension, player, view, input);
    }

    static void writeView(RegistryFriendlyByteBuf buffer, AimGeometry.View view) {
        buffer.writeFloat(view.yaw()).writeFloat(view.pitch()).writeFloat(view.dx()).writeFloat(view.dy()).writeFloat(view.dz());
    }

    static AimGeometry.View readView(RegistryFriendlyByteBuf buffer) {
        return new AimGeometry.View(buffer.readFloat(), buffer.readFloat(), buffer.readFloat(), buffer.readFloat(), buffer.readFloat());
    }

    @Override public Type<CombatAimInputPayload> type() { return TYPE; }
}
