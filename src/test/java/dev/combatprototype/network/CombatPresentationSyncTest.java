package dev.combatprototype.network;

import dev.combatprototype.network.CombatPresentationPayload.Action;
import dev.combatprototype.network.CombatPresentationPayload.Availability;
import dev.combatprototype.network.CombatPresentationPayload.Clock;
import dev.combatprototype.network.CombatPresentationPayload.Defense;
import dev.combatprototype.network.CombatPresentationPayload.Event;
import dev.combatprototype.network.CombatPresentationPayload.Feedback;
import dev.combatprototype.network.CombatPresentationPayload.Retired;
import dev.combatprototype.network.CombatPresentationPayload.Score;
import dev.combatprototype.network.CombatPresentationPayload.Subject;
import dev.combatprototype.network.CombatPresentationSync.Protection;
import dev.combatprototype.network.CombatPresentationSync.Session;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CombatPresentationSyncTest {
    private static final UUID SESSION = new UUID(1, 2);
    private static final UUID PLAYER = new UUID(3, 4);
    private static final int ENTITY = 21;
    private static final long START = 12_345_678_901L;

    @Test
    void codecPreservesAllEventsIdentityAndLegacySentinels() {
        var subject = new Subject(ENTITY, PLAYER, START + 1);
        for (Event event : List.of(
                new Clock(),
                new Retired(subject),
                new Defense(subject, 14, "b_step", START, START + 10, true, "confirmed"),
                new Action(subject, 14, "b_step", "protection", START, START + 3, false, "invalidated"),
                new Availability(subject, "interact", "unknown", "无有效判定", -1),
                new Feedback(subject, -1, -1, "miss", 0),
                new Score(subject, START + 2, "damage", -9, "settled", 0))) {
            var original = packet(event);
            var buf = buffer();
            try {
                CombatPresentationPayload.CODEC.encode(buf, original);
                assertEquals(original, CombatPresentationPayload.CODEC.decode(buf));
                assertEquals(0, buf.readableBytes());
            } finally {
                buf.release();
            }
        }
    }

    @Test
    void codecRejectsUnknownEventsAndOversizeLabels() {
        var buf = buffer();
        try {
            CombatPresentationPayload.CODEC.encode(buf, packet(new Clock()));
            buf.setByte(buf.writerIndex() - 1, 255);
            assertThrows(DecoderException.class, () -> CombatPresentationPayload.CODEC.decode(buf));
            buf.clear();
            var subject = new Subject(ENTITY, PLAYER, 1);
            var tooLong = packet(new Feedback(subject, 1, 1, "界".repeat(65), -1));
            assertThrows(EncoderException.class, () -> CombatPresentationPayload.CODEC.encode(buf, tooLong));
        } finally {
            buf.release();
        }
    }

    @Test
    void clockAdvancesOncePerNewServerTickAcrossDimensionFrames() {
        var session = new Session<>();
        assertTrue(session.advanceClock(START));
        var first = session.frame(Level.OVERWORLD, START, new Clock());
        var nether = session.frame(Level.NETHER, START, new Clock());
        assertEquals(first.session(), nether.session());
        assertEquals(Level.NETHER.location(), nether.dimension());
        assertEquals(first.sequence() + 1, nether.sequence());
        assertFalse(session.advanceClock(START));
        assertFalse(session.advanceClock(START - 1));
        assertTrue(session.advanceClock(START + 1));
        var next = session.frame(Level.OVERWORLD, START + 1, new Clock());
        assertEquals(nether.sequence() + 1, next.sequence());
        assertEquals(START + 1, next.serverTick());
        var otherRun = new Session<>().frame(Level.OVERWORLD, START, new Clock());
        assertNotEquals(first.session(), otherRun.session());
        assertEquals(first.sequence(), otherRun.sequence());
    }

    @Test
    void lateTrackingReceivesRemainingPhaseWithoutHistoricalOneShots() {
        var session = new Session<>();
        var binding = session.bind(new Object(), PLAYER, ENTITY, Level.OVERWORLD);
        var frames = new ArrayList<CombatPresentationPayload>();
        var feedback = new Feedback(binding.subject, 400, 1, "hit", 33);
        var oneShot = session.adapterFrame(binding, START, feedback);
        assertEquals(feedback, oneShot.event());
        var opened = Protection.sample(START, START, 10, false);
        assertTrue(session.syncPhase(binding, START, opened, false, frames::add));
        var initialDefense = assertInstanceOf(Defense.class, frames.getFirst().event());
        frames.clear();

        long trackingTick = START + 6;
        var current = Protection.sample(trackingTick, START, 4, false);
        assertFalse(session.syncPhase(binding, trackingTick, current, false, frames::add));
        session.snapshot(binding, trackingTick, current, frames::add);
        assertEquals(2, frames.size());
        var defense = assertInstanceOf(Defense.class, frames.getFirst().event());
        var action = assertInstanceOf(Action.class, frames.getLast().event());
        assertEquals(initialDefense, defense);
        assertEquals("b_step", defense.kind());
        assertEquals("protection", action.phase());
        assertEquals(START, action.startTick());
        assertEquals(START + 10, defense.endTickExclusive());
        assertEquals(4, defense.endTickExclusive() - frames.getFirst().serverTick());
        assertEquals(defense.instanceId(), action.instanceId());
        assertTrue(frames.getFirst().sequence() > oneShot.sequence());
        assertNull(session.adapterFrame(binding, trackingTick, defense));
        frames.clear();
        session.snapshot(binding, START + 10, current, frames::add);
        assertTrue(frames.isEmpty());
    }

    @Test
    void firstTrackingPublicationRecordsPhaseForCancellationBeforePostTick() {
        var session = new Session<>();
        var binding = session.bind(new Object(), PLAYER, ENTITY, Level.OVERWORLD);
        var frames = new ArrayList<CombatPresentationPayload>();
        assertTrue(session.syncPhase(binding, START, Protection.sample(START, START, 10, false),
                false, frames::add));
        var opening = assertInstanceOf(Defense.class, frames.getFirst().event());
        frames.clear();
        assertFalse(session.syncPhase(binding, START, Protection.sample(START, START, 10, false),
                false, frames::add));
        assertTrue(frames.isEmpty());

        long cancelledAt = START + 2;
        assertNull(Protection.sample(cancelledAt, START, 8, true));
        assertTrue(session.syncPhase(binding, cancelledAt, null, true, frames::add));
        assertEquals(2, frames.size());
        var defence = assertInstanceOf(Defense.class, frames.getFirst().event());
        assertEquals(new Defense(binding.subject, opening.instanceId(), "b_step", START, cancelledAt,
                false, "emergency_override"), defence);
        var action = assertInstanceOf(Action.class, frames.getLast().event());
        assertEquals(cancelledAt, action.endTickExclusive());
        assertFalse(action.active());
    }

    @Test
    void staleBindingsCannotPublishOrRemoveReplacementGeneration() {
        var session = new Session<>();
        Object player = new Object();
        Object replacement = new Object();
        var original = session.bind(player, PLAYER, ENTITY, Level.OVERWORLD);
        assertTrue(original.matches(player, ENTITY, Level.OVERWORLD));
        assertTrue(session.remove(original));
        var retired = session.frame(Level.OVERWORLD, START, new Retired(original.subject));
        var nether = session.bind(player, PLAYER, ENTITY, Level.NETHER);
        assertFalse(nether.matches(player, ENTITY, Level.OVERWORLD));
        assertTrue(nether.subject.generation() > original.subject.generation());
        assertFalse(session.remove(original));
        assertSame(nether, session.find(PLAYER));

        assertTrue(session.remove(nether));
        var respawn = session.bind(replacement, PLAYER, ENTITY, Level.NETHER);
        assertFalse(respawn.matches(player, ENTITY, Level.NETHER));
        assertTrue(respawn.subject.generation() > nether.subject.generation());
        assertFalse(session.remove(nether));
        assertNull(session.adapterFrame(nether, START + 1, new Feedback(nether.subject, 1, 1, "hit", 33)));
        var frames = new ArrayList<CombatPresentationPayload>();
        session.snapshot(nether, START + 1, Protection.sample(START + 1, START, 9, false), frames::add);
        assertTrue(frames.isEmpty());
        var active = session.adapterFrame(respawn, START + 1, new Feedback(respawn.subject, 1, 1, "hit", 33));
        assertEquals(retired.session(), active.session());
        assertTrue(active.sequence() > retired.sequence());
    }

    private static CombatPresentationPayload packet(Event event) {
        return new CombatPresentationPayload(SESSION, Level.NETHER.location(), START + 8, START, event);
    }

    private static RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
    }
}
