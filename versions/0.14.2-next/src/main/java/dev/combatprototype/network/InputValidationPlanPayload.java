package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Optional, explicitly enabled isolated-client test coordination; never a combat authority. */
public record InputValidationPlanPayload(long run, int scenario, int target) implements CustomPacketPayload {
    public static final Type<InputValidationPlanPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "input_validation_plan"));
    public static final StreamCodec<RegistryFriendlyByteBuf, InputValidationPlanPayload> CODEC = StreamCodec.of(
            (b, v) -> { b.writeLong(v.run); b.writeInt(v.scenario); b.writeInt(v.target); },
            b -> new InputValidationPlanPayload(b.readLong(), b.readInt(), b.readInt()));
    @Override public Type<InputValidationPlanPayload> type() { return TYPE; }
}
