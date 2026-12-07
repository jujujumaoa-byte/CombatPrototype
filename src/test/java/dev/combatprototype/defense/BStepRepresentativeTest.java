package dev.combatprototype.defense;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BStepRepresentativeTest {
    @Test
    void movementOctantsFollowYawAndActualDisplacement() {
        var directions = new String[]{"forward", "forward_left", "left", "back_left", "back", "back_right",
                "right", "forward_right"};
        for (int index = 0; index < directions.length; index++) {
            double angle = index * Math.PI / 4;
            var landed = new Vec3(-Math.cos(angle), 0, Math.sin(angle));
            var phase = BStepManager.representativeStep(17, 100, landed, 1, 90);
            assertEquals("ux03_b_step_" + directions[index], phase.actionId());
            assertEquals("step", phase.phase());
            assertEquals(17, phase.instanceId());
            assertEquals(100, phase.startTick());
            assertEquals(103, phase.endTickExclusive());
        }
    }

    @Test
    void clippedMovementIsShortAndAStationaryOrVerticalResultDoesNotPose() {
        var clipped = BStepManager.representativeStep(18, 200, new Vec3(-0.3, 0, 0), 1, 0);
        assertEquals("ux03_b_step_right", clipped.actionId());
        assertEquals("short_step", clipped.phase());
        assertEquals(202, clipped.endTickExclusive());
        assertNull(BStepManager.representativeStep(18, 200, Vec3.ZERO, 1, 0));
        assertNull(BStepManager.representativeStep(18, 200, new Vec3(0, 0.3, 0), 1, 0));
    }
}
