package dev.combatprototype.visuals.client;

import static dev.combatprototype.visuals.client.SwordChargePose.Phase.CHARGE_HOLD;
import static dev.combatprototype.visuals.client.SwordChargePose.Phase.CHARGE_LOOP;
import static dev.combatprototype.visuals.client.SwordChargePose.Phase.SLASH;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

final class SwordChargePoseTest {
    private static final SwordChargePose.Key HOLD = new SwordChargePose.Key(CHARGE_HOLD, .7);
    private static final SwordChargePose.Key EARLY = new SwordChargePose.Key(CHARGE_LOOP, .22);
    private static final float[] BASE = {0, 0, 0, 0, 0, 0};

    @Test
    void heldPoseCrossesWindupBeforeTheUnchangedSlashClockStarts() {
        var timeline = new SwordChargePose();
        timeline.begin(15, false, 0, null);
        var before = timeline.sample(100, HOLD);
        timeline.stopCharging(100, HOLD, true);
        assertEquals(SwordChargePose.Stage.RELEASE_TRANSITION, timeline.sample(100, null).stage());
        assertEquals(before.pose(), timeline.sample(100.9, null).pose());
        timeline.awaitConfirmation(15, 101);
        assertEquals(before.pose(), timeline.sample(101, null).pose());
        assertEquals(new SwordChargePose.Frame(new SwordChargePose.Key(SLASH, 0)), timeline.sample(103, null).pose());

        assertTrue(timeline.confirmSlash(15, 107, true, null, 2, 11));
        assertFalse(timeline.sample(107, null).left(), "A changed option must not change the side of the in-flight swing");
        assertEquals(before.branch(), timeline.sample(107, null).branch());
        assertEquals(0, timeline.sample(107.9, null).key().fraction(), 1e-6);
        timeline.beginRenderedSlash(107);
        assertEquals(.5, timeline.sample(108, null).key().fraction(), 1e-6);
        assertEquals(SwordChargePose.Stage.RECOVERY, timeline.sample(109, null).stage());
        assertNull(timeline.sample(120, null));
        assertFalse(timeline.confirmSlash(15, 125, false, null, 2, 11));
    }

    @Test
    void earlyCancelFadesFromTheActualPoseAndCannotBecomeASwing() {
        var timeline = new SwordChargePose();
        timeline.begin(8, true, 0, null);
        var actual = timeline.sample(30, EARLY).pose();
        timeline.stopCharging(30, EARLY, false);
        assertEquals(actual, timeline.sample(30, null).pose());
        assertEquals(SwordChargePose.Stage.CANCEL_TRANSITION, timeline.sample(32, null).stage());
        assertFalse(timeline.confirmSlash(8, 32, true, null, 2, 11));
        timeline.tick(35, null);
        assertNull(timeline.sample(35, null));
    }

    @Test
    void interruptedWindupRetainsItsCurrentBlendAndToleratesFreeze() {
        var timeline = new SwordChargePose();
        timeline.begin(11, false, 0, null);
        timeline.stopCharging(120, HOLD, true);
        timeline.awaitConfirmation(11, 120);
        var actual = timeline.sample(121, null).pose();
        timeline.thaw(40);
        assertEquals(actual, timeline.sample(161, null).pose());
        timeline.cancel(161, null);
        assertEquals(actual, timeline.sample(161, null).pose());
        assertFalse(timeline.confirmSlash(11, 162, false, null, 2, 11));
    }

    @Test
    void nearFullCancelWithoutWindupNeverMovesTowardTheStartingKey() {
        var timeline = new SwordChargePose();
        timeline.begin(12, false, 0, null);
        var before = timeline.sample(117, HOLD);
        timeline.stopCharging(117, HOLD, true);
        timeline.tick(119, null);
        assertEquals(SwordChargePose.Stage.CANCEL_TRANSITION, timeline.sample(119, null).stage());
        assertEquals(before.pose(), timeline.sample(119, null).pose());
        timeline.tick(124, null);
        assertNull(timeline.sample(124, null));
    }

    @Test
    void freshChargeAndFollowupTokensCannotReviveAnEarlierSwing() {
        var timeline = new SwordChargePose();
        timeline.begin(20, true, 0, null);
        timeline.stopCharging(50, EARLY, false);
        var leaving = timeline.sample(52, null);
        timeline.begin(21, true, 52, leaving);
        assertEquals(leaving.pose(), timeline.sample(52, EARLY).pose());
        assertFalse(timeline.confirmSlash(20, 53, true, EARLY, 2, 11));
        assertEquals(SwordChargePose.Stage.CHARGE_HOLD, timeline.sample(53, EARLY).stage());
    }

    @Test
    void interpolationWrapsShortestPathAndFadesBackToIncomingPose() {
        var from = new SwordChargePose.Frame(EARLY);
        var to = new SwordChargePose.Frame(HOLD);
        float radians = (float) Math.PI / 180;
        float[] change = SwordPoseSampler.sample(new SwordChargePose.Blend(from, to, .5F), BASE,
                key -> key == EARLY ? new float[]{179 * radians, 0, 0, 2, 0, 0}
                        : new float[]{-179 * radians, 0, 0, 6, 0, 0});
        assertEquals(Math.PI, change[0], .001);
        assertEquals(4, change[3], .001);
        var cancel = new SwordChargePose.Blend(from, null, .5F);
        assertEquals(1, SwordPoseSampler.sample(cancel, BASE, key -> new float[]{0, 0, 0, 2, 0, 0})[3], .001);
    }
}
