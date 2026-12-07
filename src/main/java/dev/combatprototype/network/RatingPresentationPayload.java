package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import dev.combatprototype.rating.RatingRank;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record RatingPresentationPayload(ResourceLocation dimension, RatingRank rank, RatingRank projected,
                                        @Nullable RatingRank landing, int fill, int projectedFill, int transitionTicks,
                                        int sssTicks, int rageBand, int voidCooldown, int gardenCooldown,
                                        int ultimateCooldown, int emergencyCooldown, long spendId, int spendFrom,
                                        int spendTo, boolean critical) implements CustomPacketPayload {
    public static final Type<RatingPresentationPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "rating_presentation"));
    public static Consumer<RatingPresentationPayload> clientReceiver = ignored -> {};
    public static final StreamCodec<RegistryFriendlyByteBuf, RatingPresentationPayload> CODEC = StreamCodec.of(
            (buf, state) -> {
                buf.writeResourceLocation(state.dimension);
                buf.writeEnum(state.rank);
                buf.writeEnum(state.projected);
                buf.writeBoolean(state.landing != null);
                if (state.landing != null) buf.writeEnum(state.landing);
                buf.writeVarInt(state.fill);
                buf.writeVarInt(state.projectedFill);
                buf.writeVarInt(state.transitionTicks);
                buf.writeVarInt(state.sssTicks);
                buf.writeVarInt(state.rageBand);
                buf.writeVarInt(state.voidCooldown);
                buf.writeVarInt(state.gardenCooldown);
                buf.writeVarInt(state.ultimateCooldown);
                buf.writeVarInt(state.emergencyCooldown);
                buf.writeVarLong(state.spendId);
                buf.writeVarInt(state.spendFrom);
                buf.writeVarInt(state.spendTo);
                buf.writeBoolean(state.critical);
            }, buf -> new RatingPresentationPayload(buf.readResourceLocation(), buf.readEnum(RatingRank.class),
                    buf.readEnum(RatingRank.class), buf.readBoolean() ? buf.readEnum(RatingRank.class) : null,
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarLong(),
                    buf.readVarInt(), buf.readVarInt(), buf.readBoolean()));

    @Override public Type<RatingPresentationPayload> type() { return TYPE; }
}
