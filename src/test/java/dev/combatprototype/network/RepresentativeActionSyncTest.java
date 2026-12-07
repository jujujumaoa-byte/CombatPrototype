package dev.combatprototype.network;

import dev.combatprototype.network.CombatPresentationPayload.Action;
import dev.combatprototype.network.CombatPresentationPayload.Availability;
import dev.combatprototype.network.CombatPresentationPayload.Defense;
import dev.combatprototype.network.CombatPresentationSync.ActionPhase;
import dev.combatprototype.network.CombatPresentationSync.Protection;
import dev.combatprototype.network.CombatPresentationSync.Session;
import io.netty.buffer.Unpooled;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

class RepresentativeActionSyncTest {
    private final UUID player = new UUID(11, 17);
    private final Session<String> session = new Session<>();
    private final CombatPresentationSync.Binding<String> binding = session.bind("player", player, 24, Level.OVERWORLD);
    private final List<CombatPresentationPayload> sent = new ArrayList<>();

    @Test
    void redirectReplacesDirectlyAndOnlyCurrentRecoveryCanBeCanceled() {
        var neutral = new ActionPhase(20, "ux03_punch_neutral", "windup", 100, 103);
        var forward = new ActionPhase(20, "ux03_punch_forward", "windup", 100, 104);
        var recovery = new ActionPhase(20, "ux03_punch_forward", "recovery", 104, 110);
        session.updateAction(binding, 100, null, neutral, "started", sent::add);
        session.updateAction(binding, 101, neutral, forward, "redirected", sent::add);
        session.updateAction(binding, 104, forward, recovery, "active", sent::add);
        session.updateAction(binding, 105, forward, null, "interrupted", sent::add);

        assertEquals(List.of(neutral.wire(binding.subject, 100, true, "started"),
                forward.wire(binding.subject, 101, true, "redirected"),
                recovery.wire(binding.subject, 104, true, "active")), sent.stream().map(CombatPresentationPayload::event).toList());
        assertEquals(sent.get(0).sequence() + 2, sent.get(2).sequence());
        session.updateAction(binding, 105, recovery, null, "defense", sent::add);
        assertEquals(recovery.wire(binding.subject, 105, false, "defense"), sent.getLast().event());
        session.snapshotAction(binding, 106, null, sent::add);
        assertEquals(4, sent.size());
    }

    @Test
    void supportedRedirectCanAdoptAnEarlierUnpublishedStartButNeverResurrectTheInstance() {
        var adopted = new ActionPhase(20, "ux03_punch_left", "windup", 100, 104);
        session.updateAction(binding, 101, null, adopted, "started", sent::add);
        assertTrue(sent.isEmpty());
        session.adoptRedirectedPunch(binding, 101, adopted, sent::add);
        assertEquals(100, assertInstanceOf(Action.class, sent.getLast().event()).startTick());
        session.updateAction(binding, 102, adopted, null, "unsupported_redirect", sent::add);
        assertFalse(assertInstanceOf(Action.class, sent.getLast().event()).active());
        session.adoptRedirectedPunch(binding, 102, adopted, sent::add);
        var newer = new ActionPhase(21, "ux03_punch_neutral", "windup", 102, 105);
        session.updateAction(binding, 102, null, newer, "started", sent::add);
        session.adoptRedirectedPunch(binding, 103, adopted, sent::add);
        session.updateAction(binding, 103, adopted, null, "interrupted", sent::add);
        assertEquals(3, sent.size());
    }

    @Test
    void lateSnapshotUsesCurrentPhaseAndOriginalBoundsAndStopsAtExclusiveEnd() {
        var guard = new ActionPhase(30, "ux03_basic_parry", "guard", 200, 206);
        var confirm = new ActionPhase(30, "ux03_basic_parry", "confirm", 203, 207);
        session.updateAction(binding, 200, null, guard, "started", sent::add);
        session.updateAction(binding, 203, guard, confirm, "confirmed", sent::add);
        sent.clear();
        session.snapshotAction(binding, 206, null, sent::add);
        assertEquals(206, sent.getFirst().serverTick());
        assertEquals(confirm.wire(binding.subject, 206, true, "confirmed"), sent.getFirst().event());
        session.snapshotAction(binding, 207, null, sent::add);
        assertEquals(1, sent.size());
        session.expireAction(binding, 207, null, false, sent::add);
        assertEquals(confirm.wire(binding.subject, 207, false, "expired"), sent.getLast().event());
        var replacement = session.bind("replacement", player, 27, Level.OVERWORLD);
        session.snapshotAction(replacement, 207, null, sent::add);
        session.updateAction(binding, 207, null, new ActionPhase(31, "ux03_basic_parry", "guard", 207, 213),
                "started", sent::add);
        assertEquals(2, sent.size());
    }

    @Test
    void newDefenseReplacesARecoveryButStaleCleanupCannotEndTheGuardOrConfirm() {
        var windup = new ActionPhase(32, "ux03_punch_right", "windup", 250, 253);
        var recovery = new ActionPhase(32, "ux03_punch_right", "recovery", 253, 259);
        var guard = new ActionPhase(7, "ux03_basic_parry", "guard", 254, 260);
        var confirm = new ActionPhase(7, "ux03_basic_parry", "confirm", 256, 260);
        session.updateAction(binding, 250, null, windup, "started", sent::add);
        session.updateAction(binding, 253, windup, recovery, "active", sent::add);
        sent.clear();
        session.updateAction(binding, 254, null, guard, "started", sent::add);
        session.updateAction(binding, 254, recovery, null, "interrupted", sent::add);
        session.updateAction(binding, 256, guard, confirm, "confirmed", sent::add);
        session.updateAction(binding, 256, guard, null, "input_cancel", sent::add);
        session.updateAction(binding, 257, confirm, null, "right_click", sent::add);
        assertEquals(List.of(recovery.wire(binding.subject, 254, false, "replaced"),
                guard.wire(binding.subject, 254, true, "started"), confirm.wire(binding.subject, 256, true, "confirmed"),
                confirm.wire(binding.subject, 257, false, "right_click")), sent.stream().map(CombatPresentationPayload::event).toList());
    }

    @Test
    void stepSnapshotDoesNotReplaceTheProtectionPilotAndEmergencyEndsOnlyCurrentStep() {
        var protection = new Protection(300, 310);
        var step = new ActionPhase(40, "ux03_b_step_forward_right", "short_step", 300, 302);
        session.updateAction(binding, 300, null, step, "started", sent::add);
        session.syncPhase(binding, 300, protection, false, sent::add);
        assertInstanceOf(Defense.class, sent.get(1).event());
        assertEquals("protection", assertInstanceOf(Action.class, sent.get(2).event()).phase());
        session.snapshotAction(binding, 301, protection, sent::add);
        session.snapshotAction(binding, 301, null, sent::add);
        assertEquals(step.wire(binding.subject, 301, true, "confirmed"), sent.getLast().event());
        assertEquals(4, sent.size());
        session.expireAction(binding, 301, null, true, sent::add);
        assertEquals(step.wire(binding.subject, 301, false, "emergency_override"), sent.getLast().event());
        session.snapshot(binding, 301, protection, sent::add);
        assertEquals("b_step", assertInstanceOf(Action.class, sent.getLast().event()).actionId());
    }

    @Test
    void chargeHeartbeatExtendsTheHoldAndReleaseConsumesItsTokenOnce() {
        var hold = new ActionPhase(41, "ux03_punch_charge", "charge", 350, 401);
        var extended = new ActionPhase(41, "ux03_punch_charge", "charge", 350, 411);
        var windup = new ActionPhase(41, "ux03_punch_half", "windup", 367, 371);
        session.updateAction(binding, 350, null, hold, "started", sent::add);
        session.updateAction(binding, 360, hold, extended, "held", sent::add);
        session.snapshotAction(binding, 366, null, sent::add);
        session.updateAction(binding, 367, extended, null, "release_consumed", sent::add);
        session.updateAction(binding, 367, null, windup, "started", sent::add);
        session.updateAction(binding, 367, extended, null, "client_cancel", sent::add);
        session.updateAction(binding, 367, null, windup, "started", sent::add);
        assertEquals(List.of(hold.wire(binding.subject, 350, true, "started"),
                extended.wire(binding.subject, 360, true, "held"),
                extended.wire(binding.subject, 366, true, "confirmed"),
                extended.wire(binding.subject, 367, false, "release_consumed"),
                windup.wire(binding.subject, 367, true, "started")), sent.stream().map(CombatPresentationPayload::event).toList());
    }

    @Test
    void canceledOrExpiredHoldCannotBeRefreshedOrReplayed() {
        var canceled = new ActionPhase(42, "ux03_punch_charge", "charge", 350, 401);
        session.updateAction(binding, 350, null, canceled, "started", sent::add);
        session.updateAction(binding, 352, canceled, null, "client_cancel", sent::add);
        session.updateAction(binding, 352, canceled, null, "client_cancel", sent::add);
        session.snapshotAction(binding, 352, null, sent::add);
        assertEquals(2, sent.size());

        var expired = new ActionPhase(43, "ux03_punch_charge", "charge", 353, 404);
        session.updateAction(binding, 353, null, expired, "started", sent::add);
        session.snapshotAction(binding, 404, null, sent::add);
        session.expireAction(binding, 404, null, false, sent::add);
        session.updateAction(binding, 405, expired, new ActionPhase(43, "ux03_punch_charge", "charge", 353, 465),
                "held", sent::add);
        session.updateAction(binding, 405, null, new ActionPhase(43, "ux03_punch_charge", "charge", 405, 465),
                "started", sent::add);
        assertEquals(4, sent.size());
        assertEquals(expired.wire(binding.subject, 404, false, "expired"), sent.getLast().event());
    }

    @Test
    void swordActiveOwnsItsIntervalAfterTheWindupHandsOff() {
        var windup = new ActionPhase(42, "ux03_sword_sweep", "windup", 350, 356);
        var active = new ActionPhase(42, "ux03_sword_sweep", "active", 356, 358);
        assertTrue(windup.meleeAttack());
        assertFalse(active.meleeAttack());
        session.updateAction(binding, 350, null, windup, "started", sent::add);
        session.updateAction(binding, 356, windup, active, "active", sent::add);
        session.updateAction(binding, 356, windup, null, "interrupted", sent::add);
        session.snapshotAction(binding, 357, null, sent::add);
        session.snapshotAction(binding, 358, null, sent::add);
        session.expireAction(binding, 358, null, false, sent::add);
        assertEquals(List.of(windup.wire(binding.subject, 350, true, "started"),
                active.wire(binding.subject, 356, true, "active"), active.wire(binding.subject, 357, true, "confirmed"),
                active.wire(binding.subject, 358, false, "expired")), sent.stream().map(CombatPresentationPayload::event).toList());
    }

    @Test
    void axeGuardAndHeldEndOnceAndNativeReceiptsDoNotStartOrReplaceAPose() {
        var nativeUse = new Availability(binding.subject, "native_block_use", "attempt_accepted", "unknown", -1);
        assertEquals(nativeUse, session.adapterFrame(binding, 350, nativeUse).event());
        session.snapshotAction(binding, 350, null, sent::add);
        assertTrue(sent.isEmpty());

        var guard = new ActionPhase(14, "ux03_axe_defense", "guard", 351, 371);
        var held = new ActionPhase(14, "ux03_axe_defense", "held", 356, 366);
        session.updateAction(binding, 351, null, guard, "started", sent::add);
        session.updateAction(binding, 356, guard, held, "confirmed", sent::add);
        assertEquals(nativeUse, session.adapterFrame(binding, 357, nativeUse).event());
        session.snapshotAction(binding, 357, null, sent::add);
        session.updateAction(binding, 358, held, null, "released", sent::add);
        session.updateAction(binding, 358, held, null, "interrupted", sent::add);
        session.snapshotAction(binding, 359, null, sent::add);
        assertEquals(List.of(guard.wire(binding.subject, 351, true, "started"),
                held.wire(binding.subject, 356, true, "confirmed"), held.wire(binding.subject, 357, true, "confirmed"),
                held.wire(binding.subject, 358, false, "released")), sent.stream().map(CombatPresentationPayload::event).toList());
    }

    @Test
    void actionWireRoundTripsTheSameLongTokenAsTheLegacyCue() {
        long token = 12_345_678_901L;
        var recovery = new ActionPhase(token, "ux03_punch_right", "recovery", 407, 412);
        var cue = new MeleeVisualPayload(player, binding.subject.entityId(), Level.OVERWORLD.location(), token,
                MeleeVisualPayload.Move.JAB, MeleeVisualPayload.Phase.STRIKE, 4);
        var packet = session.frame(Level.OVERWORLD, 407, recovery.wire(binding.subject, 407, true, "active"));
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        try {
            CombatPresentationPayload.CODEC.encode(buf, packet);
            MeleeVisualPayload.CODEC.encode(buf, cue);
            var decoded = CombatPresentationPayload.CODEC.decode(buf);
            var legacy = MeleeVisualPayload.CODEC.decode(buf);
            assertEquals(packet, decoded);
            assertEquals(cue, legacy);
            assertEquals(legacy.token(), assertInstanceOf(Action.class, decoded.event()).instanceId());
            assertEquals(0, buf.readableBytes());
        } finally {
            buf.release();
        }
    }
}
