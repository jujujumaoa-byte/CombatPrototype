package dev.combatprototype.network;

import dev.combatprototype.rating.RatingRank;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CombatPresentationPayloadTest {
    private static final ResourceLocation DIMENSION = ResourceLocation.withDefaultNamespace("the_nether");
    private static final UUID ENTITY = new UUID(14, 27);

    @Test void ratingRoundTripsNullableLandingAndDistinctTimers() {
        for (var landing : new RatingRank[]{null, RatingRank.NONE, RatingRank.C}) {
            var frame = new RatingPresentationPayload(DIMENSION, RatingRank.SSS, RatingRank.A, landing,
                    1000, 731, 9, 585, 2, 44, 55, 66, 77, 12345678901L, 812, 307, true);
            roundTrip(RatingPresentationPayload.CODEC, frame);
        }
    }

    @Test void awakeningPhasesAndWorldCuesKeepGenerationAndEntityIdentity() {
        for (byte phase : new byte[]{AwakeningPresentationPayload.START, AwakeningPresentationPayload.RESCUE,
                AwakeningPresentationPayload.END}) {
            for (byte situation = 0; situation <= AwakeningPresentationPayload.RARE_NEAR_DEATH; situation++) {
                roundTrip(AwakeningPresentationPayload.CODEC, new AwakeningPresentationPayload(DIMENSION, 12345678901L,
                        phase, situation));
            }
        }
        roundTrip(PerfectDodgePresentationPayload.CODEC, new PerfectDodgePresentationPayload(DIMENSION, 42, ENTITY,
                12345678901L, new Vec3(-13.5, 65.5, 0.25), -137.25F));
    }

    @Test void redEyeStartCarriesAuthoritativeAudioPositionAndExpiresAtTheDecisionTick() {
        long expiry = 12345678901L;
        var start = new RedEyePresentationPayload(DIMENSION, 42, ENTITY, true, 12, expiry, new Vec3(-13.5, 65.5, 0.25));
        var end = new RedEyePresentationPayload(DIMENSION, 42, ENTITY, false, 0, 0, Vec3.ZERO);
        roundTrip(RedEyePresentationPayload.CODEC, start);
        roundTrip(RedEyePresentationPayload.CODEC, end);
        assertEquals(12, start.remainingTicks(expiry - 50));
        assertEquals(1, start.remainingTicks(expiry - 1));
        assertEquals(0, start.remainingTicks(expiry));
        assertEquals(0, start.remainingTicks(expiry + 1));
        assertEquals(0, end.remainingTicks(0));
    }

    private static <T> void roundTrip(StreamCodec<RegistryFriendlyByteBuf, T> codec, T packet) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        try {
            codec.encode(buffer, packet);
            assertEquals(packet, codec.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }
}
