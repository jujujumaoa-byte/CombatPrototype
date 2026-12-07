package dev.combatprototype.defense;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class DirectionalDodgeTest {
    @ParameterizedTest
    @CsvSource({"1,0,0,0,0.5", "-1,0,0,0,-0.5", "0,1,0,0.5,0", "0,-1,0,-0.5,0",
            "1,0,90,-0.5,0", "1,0,180,0,-0.5", "1,0,270,0.5,0", "0,1,90,0,0.5"})
    void cardinalInputUsesMinecraftYaw(float forward, float left, float yaw, double x, double z) {
        var motion = DirectionalDodge.request(forward, left, yaw, 0.5);
        assertNotNull(motion); assertEquals(x, motion.x(), 1.0E-9); assertEquals(z, motion.z(), 1.0E-9);
    }
    @ParameterizedTest
    @CsvSource({"1,1", "1,-1", "-1,1", "-1,-1", "0.1,0.1"})
    void diagonalAndSmallAnalogInputHaveTheSameTotalDistance(float forward, float left) {
        var motion = DirectionalDodge.request(forward, left, 37, 0.5);
        assertNotNull(motion); assertEquals(0.5, Math.hypot(motion.x(), motion.z()), 1.0E-9);
    }
    @Test void noInputAndMalformedInputsNeverCreateMotion() {
        assertNull(DirectionalDodge.request(0, 0, 0, 0.5));
        assertNull(DirectionalDodge.request(Float.NaN, 0, 0, 0.5));
        assertNull(DirectionalDodge.request(1, Float.POSITIVE_INFINITY, 0, 0.5));
        assertNull(DirectionalDodge.request(2, 0, 0, 0.5));
        assertNull(DirectionalDodge.request(1, 0, Float.NaN, 0.5));
        assertNull(DirectionalDodge.request(1, 0, 0, Double.POSITIVE_INFINITY));
    }
}
