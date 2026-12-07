package dev.combatprototype.aim;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SoftAimMotionTest {
    private static SoftAimMotion.Offset track(SoftAimMotion motion, int fps, double seconds, boolean manual) {
        SoftAimMotion.Offset offset = null;
        for (int i = 0; i < (int) (seconds * fps); i++) {
            offset = motion.step(1.0 / fps, 62, 30, 4, 4, 45, 27, .3, manual);
        }
        return offset;
    }

    @Test void trackingRateIsComparableAcrossFrameRates() {
        var at30 = track(new SoftAimMotion(), 30, 1, false);
        var at60 = track(new SoftAimMotion(), 60, 1, false);
        var at144 = track(new SoftAimMotion(), 144, 1, false);
        assertTrue(at60.yaw() > 20 && at60.yaw() < 26);
        assertEquals(at30.yaw(), at60.yaw(), .3);
        assertEquals(at60.yaw(), at144.yaw(), .3);
        assertEquals(at30.pitch(), at144.pitch(), .3);
    }

    @Test void manualInputEasesOutOfAssistAndNeverChasesTheTarget() {
        var motion = new SoftAimMotion();
        var before = track(motion, 60, 1, false);
        var during = track(motion, 60, .25, true);
        var after = track(motion, 60, 2, true);
        assertTrue(during.yaw() < before.yaw() && during.yaw() > 0);
        assertEquals(0, after.yaw(), .1);
        assertEquals(0, after.pitch(), .1);
    }
}
