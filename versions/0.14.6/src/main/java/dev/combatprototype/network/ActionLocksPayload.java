package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Owner-only facts. The two independent locks are decided on the server. */
public record ActionLocksPayload(boolean slashCooldown, boolean phaseDash) implements CustomPacketPayload {
    public static final Type<ActionLocksPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "action_locks"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ActionLocksPayload> CODEC = StreamCodec.of(
            (buf, state) -> { buf.writeBoolean(state.slashCooldown); buf.writeBoolean(state.phaseDash); },
            buf -> new ActionLocksPayload(buf.readBoolean(), buf.readBoolean()));
    @Override public Type<ActionLocksPayload> type() { return TYPE; }
}
