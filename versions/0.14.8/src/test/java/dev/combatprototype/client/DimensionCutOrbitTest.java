package dev.combatprototype.client;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DimensionCutOrbitTest {
    private static final double EPSILON = 2e-6; // P1 samples were exported through Blender floats.
    private static JsonObject json() throws Exception {
        try (var stream = DimensionCutOrbitTest.class.getResourceAsStream(DimensionCutCameraSpec.RESOURCE)) {
            assertNotNull(stream);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
    private static DimensionCutOrbit.Pose sample(double tick) { return DimensionCutOrbit.sample(0, 0, 0, 0, tick, 50); }
    private static double radius(DimensionCutOrbit.Pose pose) {
        // Contract target [-.34, -.38999999, 1.04999995] in right/forward/up caster coordinates.
        double dx = pose.x() - .34, dy = pose.y() - 1.04999995, dz = pose.z() - .38999999;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
    private static double wrap(double angle) { return angle - 360 * Math.floor((angle + 180) / 360); }

    @Test void bundledCameraIsAnExactCopyOfTheReadOnlyAuthority() throws Exception {
        try (var stream = getClass().getResourceAsStream(DimensionCutCameraSpec.RESOURCE)) {
            assertNotNull(stream);
            assertEquals("238133ed79fc1d136a931bc2363a67b64d9e4b2ecc0ae7bcc14869704044ec72",
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(stream.readAllBytes())));
        }
    }

    @Test void everyAuthoritativeEndpointMatchesTheGameTrack() throws Exception {
        var samples = json().getAsJsonObject("contract").getAsJsonArray("samples");
        assertEquals(51, samples.size());
        for (var value : samples) {
            var frame = value.getAsJsonObject();
            var expected = frame.getAsJsonArray("position");
            var actual = sample(frame.get("tick").getAsDouble());
            assertEquals(-expected.get(0).getAsDouble(), actual.x(), EPSILON, "caster right at yaw 0");
            assertEquals(expected.get(2).getAsDouble(), actual.y(), EPSILON, "caster up");
            assertEquals(-expected.get(1).getAsDouble(), actual.z(), EPSILON, "caster forward at yaw 0");
        }
    }

    @Test void cutInUsesTheJsonRadiusAndDoesNotBlendFromAnArbitrarySavedView() {
        assertEquals(4.5, radius(sample(0)), 1e-9);
        assertEquals(4.325, radius(sample(1)), 1e-9);
        assertEquals(4.15, radius(sample(2)), 1e-9);
        assertEquals(3.8, radius(sample(4)), 1e-9);
        assertEquals(sample(0), sample(-1));
    }

    @Test void fractionalOrbitHasConstantRadiusAndUnwrappedLinearAngularSpeed() {
        var spec = DimensionCutCameraSpec.load();
        double total = 0;
        var previous = sample(4);
        for (double tick = 4.25; tick <= 36; tick += .25) {
            var pose = sample(tick);
            assertEquals(3.8, radius(pose), 1e-9);
            assertEquals(-35 + (tick - 4) * 11.25, spec.polar(tick).yawDegrees(), 1e-9);
            total += wrap(pose.yaw() - previous.yaw());
            previous = pose;
        }
        assertEquals(360, total, 1e-4);
        assertEquals(sample(4).x(), sample(36).x(), 1e-9);
        assertEquals(sample(4).z(), sample(36).z(), 1e-9);
        assertEquals(3.8, radius(sample(4.5)), 1e-9, "a Cartesian chord would shrink the radius");
    }

    @Test void linearDollyAndHoldRespectAllHalfOpenBoundaries() {
        assertEquals(3.8, radius(sample(36)), 1e-9);
        assertEquals(3.7, radius(sample(36.5)), 1e-9);
        assertEquals(2.8, radius(sample(41)), 1e-9);
        assertEquals(1.9, radius(sample(45.5)), 1e-9);
        assertEquals(1.8, radius(sample(46)), 1e-9);
        assertEquals(sample(46), sample(50));
        assertEquals(sample(50), sample(60));
    }

    @ParameterizedTest @ValueSource(ints = {0, 90, 180, -90})
    void capturedCasterHeadingRotatesTargetAndTrackTogether(int actorYaw) {
        double[][] forward = {{0, 1}, {-1, 0}, {0, -1}, {1, 0}};
        int index = actorYaw == 0 ? 0 : actorYaw == 90 ? 1 : actorYaw == 180 ? 2 : 3;
        double fx = forward[index][0], fz = forward[index][1];
        double targetX = 10 + .34 * fz + .38999999 * fx;
        double targetY = 64 + 1.04999995;
        double targetZ = 20 - .34 * fx + .38999999 * fz;
        for (double tick = 0; tick <= 50; tick += .5) {
            var pose = DimensionCutOrbit.sample(10, 64, 20, actorYaw, tick, 50);
            double yaw = Math.toRadians(pose.yaw()), pitch = Math.toRadians(pose.pitch());
            double dx = targetX - pose.x(), dy = targetY - pose.y(), dz = targetZ - pose.z();
            double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
            assertEquals(dx / length, -Math.sin(yaw) * Math.cos(pitch), 1e-6);
            assertEquals(dy / length, -Math.sin(pitch), 1e-6);
            assertEquals(dz / length, Math.cos(yaw) * Math.cos(pitch), 1e-6);
            assertEquals(8.02140913, pose.pitch(), 1e-5);
        }
    }

    @ParameterizedTest @ValueSource(ints = {1, 16, 50})
    void configuredDurationRescalesTheSameTrack(int duration) {
        var pose = DimensionCutOrbit.sample(0, 0, 0, 0, duration * .82, duration);
        assertEquals(sample(41).x(), pose.x(), 1e-8);
        assertEquals(sample(41).y(), pose.y(), 1e-8);
        assertEquals(sample(41).z(), pose.z(), 1e-8);
        assertEquals(sample(41).yaw(), pose.yaw(), 1e-5);
    }

    @Test void perfect100HasAStillOpeningOneOrbitAndACloseHold() {
        assertEquals(0, DimensionCutOrbit.shotTime(0));
        assertEquals(4, DimensionCutOrbit.shotTime(24));
        assertEquals(20, DimensionCutOrbit.shotTime(49), 1e-9);
        assertEquals(36, DimensionCutOrbit.shotTime(74));
        assertEquals(46, DimensionCutOrbit.shotTime(96));
        assertEquals(50, DimensionCutOrbit.shotTime(100));
        double turn = 0;
        var previous = DimensionCutOrbit.sample(0, 0, 0, 0, 24, 100);
        for (double tick = 24.25; tick <= 74; tick += .25) {
            var next = DimensionCutOrbit.sample(0, 0, 0, 0, tick, 100);
            turn += wrap(next.yaw() - previous.yaw());
            previous = next;
        }
        assertEquals(360, turn, 1e-4);
        assertEquals(1.8, radius(DimensionCutOrbit.sample(0, 0, 0, 0, 100, 100)), 1e-9);
    }

    @Test void jsonLensPreservesHorizontalFovAcrossViewportAspects() {
        for (double aspect : new double[] {1, 16.0 / 9, 9.0 / 16, 21.0 / 9}) {
            double vertical = Math.toRadians(DimensionCutOrbit.verticalFov(aspect));
            assertEquals(2 * Math.atan(36.0 / (2 * 42)), 2 * Math.atan(Math.tan(vertical / 2) * aspect), 1e-9);
        }
    }

    @Test void invalidSchemaAxesTimingAndNumbersAreRejected() throws Exception {
        var root = json();
        root.addProperty("schema", "unknown");
        assertThrows(IllegalArgumentException.class, () -> DimensionCutCameraSpec.parse(new StringReader(root.toString())));
        var axes = json();
        axes.getAsJsonObject("contract").getAsJsonObject("coordinate_system").addProperty("character_follows_camera", true);
        assertThrows(IllegalArgumentException.class, () -> DimensionCutCameraSpec.parse(new StringReader(axes.toString())));
        var timing = json();
        timing.getAsJsonObject("contract").getAsJsonArray("segments").get(1).getAsJsonObject().addProperty("end_tick", 35);
        assertThrows(IllegalArgumentException.class, () -> DimensionCutCameraSpec.parse(new StringReader(timing.toString())));
        var numbers = json();
        numbers.getAsJsonObject("contract").getAsJsonObject("camera").addProperty("lens_mm", "NaN");
        assertThrows(IllegalArgumentException.class, () -> DimensionCutCameraSpec.parse(new StringReader(numbers.toString())));
        assertThrows(IllegalArgumentException.class, () -> DimensionCutCameraSpec.load().polar(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> DimensionCutOrbit.sample(0, 0, 0, 0, 0, 0));
    }
}
