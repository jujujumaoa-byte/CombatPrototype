package dev.combatprototype.attack;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import dev.combatprototype.attack.SlashVolume.Bounds;
import static org.junit.jupiter.api.Assertions.*;

class SlashVolumeTest {
    private static Bounds tiny(double x, double y, double z) {
        return new Bounds(x - 0.001, y - 0.001, z - 0.001, x + 0.001, y + 0.001, z + 0.001);
    }

    @Test void forwardVolumeStartsAtFeetAndEndsSevenBlocksAhead() {
        var volume = SlashVolume.atFeet(100, 64, -20, 0);
        assertEquals(new Bounds(98.5, 64, -20, 101.5, 68, -13), volume.bounds());
        assertTrue(volume.intersects(tiny(100, 66, -16)));
        assertFalse(volume.intersects(tiny(100, 66, -21)));
    }

    @Test void ninetyDegreesFacesNegativeWorldX() {
        var volume = SlashVolume.atFeet(0, 0, 0, 90);
        assertTrue(volume.intersects(tiny(-6, 2, 0)));
        assertFalse(volume.intersects(tiny(0, 2, 6)));
        assertEquals(-7, volume.bounds().minX(), 1.0E-12);
        assertEquals(0, volume.bounds().maxX(), 1.0E-12);
        assertEquals(-1.5, volume.bounds().minZ(), 1.0E-12);
    }

    @Test void broadPhaseCornerIsNotAutomaticallyAHit() {
        var volume = SlashVolume.atFeet(0, 0, 0, 45);
        var corner = tiny(0.9, 2, 5.9);
        assertTrue(volume.bounds().overlaps(corner));
        assertFalse(volume.intersects(corner));
    }

    @Test void partiallyOverlappingEntityDoesNotNeedItsCenterInside() {
        var volume = SlashVolume.atFeet(0, 0, 0, 0);
        assertTrue(volume.intersects(new Bounds(1.49, 1, 2, 4, 3, 4)));
    }

    private static Stream<Bounds> separatedBoxes() {
        return Stream.of(tiny(-1.5011, 2, 3), tiny(1.5011, 2, 3), tiny(0, -0.0011, 3),
                tiny(0, 4.0011, 3), tiny(0, 2, -0.0011), tiny(0, 2, 7.0011));
    }
    @ParameterizedTest @MethodSource("separatedBoxes")
    void rejectsTargetsClearlyOutsideEachFace(Bounds box) {
        assertFalse(SlashVolume.atFeet(0, 0, 0, 0).intersects(box));
    }

    @Test void exactFaceContactCountsAsIntersection() {
        var volume = SlashVolume.atFeet(0, 0, 0, 0);
        assertTrue(volume.intersects(new Bounds(1.5, 1, 2, 2, 2, 3)));
        assertTrue(volume.intersects(new Bounds(0, 4, 2, 0.2, 5, 3)));
        assertTrue(volume.intersects(new Bounds(0, 1, 7, 0.2, 2, 8)));
    }

    @ParameterizedTest @ValueSource(doubles = {0, 45, 90, 180, 270, -135})
    void yawDoesNotRotateTheFeetBasedHeight(double yaw) {
        var volume = SlashVolume.atFeet(0, 64, 0, yaw);
        double angle = Math.toRadians(yaw);
        double x = -Math.sin(angle) * 3, z = Math.cos(angle) * 3;
        assertEquals(64, volume.bounds().minY());
        assertEquals(68, volume.bounds().maxY());
        assertTrue(volume.intersects(tiny(x, 66, z)));
        assertFalse(volume.intersects(tiny(x, 63.9, z)));
        assertFalse(volume.intersects(tiny(x, 68.1, z)));
    }

    @Test void equivalentYawTurnsProduceEquivalentVolumes() {
        var volume = SlashVolume.atFeet(0, 0, 0, 90);
        assertEquals(volume, SlashVolume.atFeet(0, 0, 0, 450));
        assertEquals(volume, SlashVolume.atFeet(0, 0, 0, -270));
    }

    @Test void remainsCorrectAtLargeWorldCoordinatesAndConfigurableSizes() {
        var volume = new SlashVolume(29_999_980, 120, -29_999_980, 0, 6, 8, 14);
        assertTrue(volume.intersects(tiny(29_999_982.5, 127, -29_999_967)));
        assertFalse(SlashVolume.atFeet(29_999_980, 120, -29_999_980, 0)
                .intersects(tiny(29_999_982.5, 127, -29_999_967)));
    }

    @Test void endpointBoxesAreNotAContinuousAngularSweep() {
        double angle = Math.toRadians(22.5);
        Bounds between = tiny(-6.5 * Math.sin(angle), 2, 6.5 * Math.cos(angle));
        assertFalse(SlashVolume.atFeet(0, 0, 0, 0).intersects(between));
        assertFalse(SlashVolume.atFeet(0, 0, 0, 45).intersects(between));
        assertTrue(SlashVolume.atFeet(0, 0, 0, 22.5).intersects(between));
    }

    @Test void rejectsMalformedGeometryBeforeCallingTheLibrary() {
        assertThrows(IllegalArgumentException.class, () -> SlashVolume.atFeet(0, 0, 0, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> SlashVolume.atFeet(Double.POSITIVE_INFINITY, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new SlashVolume(0, 0, 0, 0, 0, 4, 7));
        assertThrows(IllegalArgumentException.class, () -> new Bounds(1, 0, 0, 0, 1, 1));
    }
}
