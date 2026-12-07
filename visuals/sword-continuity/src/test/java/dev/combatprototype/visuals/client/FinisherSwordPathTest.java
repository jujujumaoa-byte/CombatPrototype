package dev.combatprototype.visuals.client;

import dev.combatprototype.finisher.FinisherTimeline;
import dev.combatprototype.network.FinisherStatePayload;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class FinisherSwordPathTest {
    @Test void fourSlotsPointInwardAndUseStraightThrustsAndCurvedSlashes() {
        Vec3 center = new Vec3(8, 112, -7);
        for (int i=0; i<4; i++) {
            var frame = new FinisherSwordPath(i, .6, center, .65, 1.8);
            assertTrue(frame.aim().dot(center.subtract(frame.guard()).normalize()) > .82);
            assertEquals(0, frame.thrust(.5).distanceTo(frame.guard().lerp(frame.contact(), .5)), 1e-9);
            assertTrue(frame.slice(.5).distanceTo(frame.slice(0).lerp(frame.slice(1), .5)) > .25);
            assertTrue(frame.slice(0).distanceTo(frame.slice(1)) > 1);
        }
    }

    @Test void presentationFinishesEachActionAtTheNextActualMilestone() {
        for (int duration : new int[]{36, 47, 200}) {
            for (int action=0; action<8; action++) {
                int start = FinisherTimeline.at(action, duration);
                int next = action == 7 ? duration : FinisherTimeline.at(action + 1, duration);
                byte stage = action % 2 == 0 ? FinisherStatePayload.THRUST : FinisherStatePayload.SLASH;
                assertEquals(0, FinisherSwordPath.progress(stage, action / 2, duration, -1), 1e-12);
                assertEquals(.5, FinisherSwordPath.progress(stage, action / 2, duration, (next-start)/2.0), 1e-12);
                assertEquals(1, FinisherSwordPath.progress(stage, action / 2, duration, next-start+5), 1e-12);
            }
        }
    }
}