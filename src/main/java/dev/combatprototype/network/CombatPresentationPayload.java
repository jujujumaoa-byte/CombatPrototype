package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import io.netty.handler.codec.DecoderException;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Optional clientbound presentation protocol v1. Sequence increases within a server session.
 * Ticks use the overworld game clock, and phase intervals include their start and exclude their end.
 * A tick or ID field uses -1 for unknown and can carry 0 for absent where inherited from an older
 * API (for example, a settled score without reinforcement).
 *
 * <p>Labels use Minecraft's length-prefixed UTF-8, bounded to 64 UTF-16 code units and 192
 * encoded bytes per label. Dimensions use the standard ResourceLocation encoding.
 *
 * <p>Defense and Action describe a current phase and can be reconstructed when tracking starts.
 * Availability and Score are owner-only. Feedback and Score are one-shot events.
 * Retired clears the subject's prior state for this recipient. A new tracking snapshot can use
 * the same subject generation with a newer sequence.
 *
 * <p>The B-step pilot uses kind and action ID {@code b_step} with action phase {@code protection}.
 * Its instance ID is scoped to this phase and subject generation. This phase describes B-step's
 * own damage coverage. An emergency override ends the published phase at the observed tick.
 */
public record CombatPresentationPayload(UUID session, ResourceLocation dimension, long sequence,
                                        long serverTick, Event event) implements CustomPacketPayload {
    public static final Type<CombatPresentationPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "combat_presentation"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CombatPresentationPayload> CODEC =
            StreamCodec.of(CombatPresentationPayload::encode, CombatPresentationPayload::decode);
    /** Delivers each frame together with the connection on which it was received. */
    public static BiConsumer<CombatPresentationPayload, Connection> clientReceiver = (ignored, connection) -> {};

    private static final int LABEL_LENGTH = 64;
    private static final int CLOCK = 0, RETIRED = 1, DEFENSE = 2, ACTION = 3,
            AVAILABILITY = 4, FEEDBACK = 5, SCORE = 6;

    public sealed interface Event permits Clock, Retired, Defense, Action, Availability, Feedback, Score {}
    public record Subject(int entityId, UUID entityUuid, long generation) {}
    public record Clock() implements Event {}
    public record Retired(Subject subject) implements Event {}
    public record Defense(Subject subject, long instanceId, String kind, long startTick,
                          long endTickExclusive, boolean active, String reason) implements Event {}
    public record Action(Subject subject, long instanceId, String actionId, String phase, long startTick,
                         long endTickExclusive, boolean active, String reason) implements Event {}
    public record Availability(Subject subject, String actionId, String eligibility, String reason,
                               long cooldownEndTick) implements Event {}
    public record Feedback(Subject subject, long instanceId, long phaseId, String result,
                           int targetEntityId) implements Event {}
    public record Score(Subject subject, long scoreSequence, String cause, int delta, String settlement,
                        long reinforcementId) implements Event {}

    @Override
    public Type<CombatPresentationPayload> type() {
        return TYPE;
    }

    private static void encode(RegistryFriendlyByteBuf buf, CombatPresentationPayload payload) {
        buf.writeUUID(payload.session());
        buf.writeResourceLocation(payload.dimension());
        buf.writeVarLong(payload.sequence());
        buf.writeVarLong(payload.serverTick());
        switch (payload.event()) {
            case Clock ignored -> buf.writeByte(CLOCK);
            case Retired state -> {
                buf.writeByte(RETIRED);
                writeSubject(buf, state.subject());
            }
            case Defense state -> {
                buf.writeByte(DEFENSE);
                writeSubject(buf, state.subject());
                buf.writeVarLong(state.instanceId());
                buf.writeUtf(state.kind(), LABEL_LENGTH);
                buf.writeVarLong(state.startTick());
                buf.writeVarLong(state.endTickExclusive());
                buf.writeBoolean(state.active());
                buf.writeUtf(state.reason(), LABEL_LENGTH);
            }
            case Action state -> {
                buf.writeByte(ACTION);
                writeSubject(buf, state.subject());
                buf.writeVarLong(state.instanceId());
                buf.writeUtf(state.actionId(), LABEL_LENGTH);
                buf.writeUtf(state.phase(), LABEL_LENGTH);
                buf.writeVarLong(state.startTick());
                buf.writeVarLong(state.endTickExclusive());
                buf.writeBoolean(state.active());
                buf.writeUtf(state.reason(), LABEL_LENGTH);
            }
            case Availability state -> {
                buf.writeByte(AVAILABILITY);
                writeSubject(buf, state.subject());
                buf.writeUtf(state.actionId(), LABEL_LENGTH);
                buf.writeUtf(state.eligibility(), LABEL_LENGTH);
                buf.writeUtf(state.reason(), LABEL_LENGTH);
                buf.writeVarLong(state.cooldownEndTick());
            }
            case Feedback state -> {
                buf.writeByte(FEEDBACK);
                writeSubject(buf, state.subject());
                buf.writeVarLong(state.instanceId());
                buf.writeVarLong(state.phaseId());
                buf.writeUtf(state.result(), LABEL_LENGTH);
                buf.writeVarInt(state.targetEntityId());
            }
            case Score state -> {
                buf.writeByte(SCORE);
                writeSubject(buf, state.subject());
                buf.writeVarLong(state.scoreSequence());
                buf.writeUtf(state.cause(), LABEL_LENGTH);
                buf.writeVarInt(state.delta());
                buf.writeUtf(state.settlement(), LABEL_LENGTH);
                buf.writeVarLong(state.reinforcementId());
            }
        }
    }

    private static CombatPresentationPayload decode(RegistryFriendlyByteBuf buf) {
        UUID session = buf.readUUID();
        ResourceLocation dimension = buf.readResourceLocation();
        long sequence = buf.readVarLong();
        long tick = buf.readVarLong();
        int tag = buf.readUnsignedByte();
        Event event = switch (tag) {
            case CLOCK -> new Clock();
            case RETIRED -> new Retired(readSubject(buf));
            case DEFENSE -> new Defense(readSubject(buf), buf.readVarLong(), buf.readUtf(LABEL_LENGTH),
                    buf.readVarLong(), buf.readVarLong(), buf.readBoolean(), buf.readUtf(LABEL_LENGTH));
            case ACTION -> new Action(readSubject(buf), buf.readVarLong(), buf.readUtf(LABEL_LENGTH),
                    buf.readUtf(LABEL_LENGTH), buf.readVarLong(), buf.readVarLong(), buf.readBoolean(),
                    buf.readUtf(LABEL_LENGTH));
            case AVAILABILITY -> new Availability(readSubject(buf), buf.readUtf(LABEL_LENGTH),
                    buf.readUtf(LABEL_LENGTH), buf.readUtf(LABEL_LENGTH), buf.readVarLong());
            case FEEDBACK -> new Feedback(readSubject(buf), buf.readVarLong(), buf.readVarLong(),
                    buf.readUtf(LABEL_LENGTH), buf.readVarInt());
            case SCORE -> new Score(readSubject(buf), buf.readVarLong(), buf.readUtf(LABEL_LENGTH),
                    buf.readVarInt(), buf.readUtf(LABEL_LENGTH), buf.readVarLong());
            default -> throw new DecoderException("Unknown combat presentation event " + tag);
        };
        return new CombatPresentationPayload(session, dimension, sequence, tick, event);
    }

    private static void writeSubject(RegistryFriendlyByteBuf buf, Subject subject) {
        buf.writeVarInt(subject.entityId());
        buf.writeUUID(subject.entityUuid());
        buf.writeVarLong(subject.generation());
    }

    private static Subject readSubject(RegistryFriendlyByteBuf buf) {
        return new Subject(buf.readVarInt(), buf.readUUID(), buf.readVarLong());
    }
}
