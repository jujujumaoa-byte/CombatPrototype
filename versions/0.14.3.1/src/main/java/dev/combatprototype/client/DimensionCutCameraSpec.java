package dev.combatprototype.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** N12 verified camera data only. NEEDS_USER_REVIEW: no rig or professional art acceptance. */
final class DimensionCutCameraSpec {
    static final String RESOURCE = "/assets/combatprototype/camera/orbit_360_then_dolly_P1_verified.json";
    record Point(double x, double y, double z) {}
    record Polar(double radius, double yawDegrees) {}
    private record Segment(int start, int end, double fromRadius, double toRadius, double fromYaw, double toYaw) {}

    private final Point target;
    private final double elevation, lens, sensorWidth;
    private final List<Segment> segments;

    private DimensionCutCameraSpec(Point target, double elevation, double lens, double sensorWidth, List<Segment> segments) {
        this.target = target;
        this.elevation = elevation;
        this.lens = lens;
        this.sensorWidth = sensorWidth;
        this.segments = List.copyOf(segments);
    }

    static DimensionCutCameraSpec load() {
        var stream = DimensionCutCameraSpec.class.getResourceAsStream(RESOURCE);
        if (stream == null) throw new IllegalStateException("Missing N12 camera contract: " + RESOURCE);
        try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return parse(reader);
        } catch (IOException | RuntimeException error) {
            throw new IllegalStateException("Invalid N12 camera contract: " + RESOURCE, error);
        }
    }

    static DimensionCutCameraSpec parse(Reader reader) {
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
        require(root.get("schema").getAsString().equals("n12-p1-camera-verified-1"), "P1 schema");
        JsonObject contract = root.getAsJsonObject("contract");
        require(contract.get("schema").getAsString().equals("n12-p0-camera-1"), "polar schema");
        require(contract.get("ticks_per_second").getAsInt() == 20, "20 ticks per second");
        JsonObject axes = contract.getAsJsonObject("coordinate_system");
        require(axes.get("space").getAsString().equals("caster_local")
                && axes.get("units").getAsString().equals("metres")
                && axes.get("right_axis").getAsString().equals("+X")
                && axes.get("forward_axis").getAsString().equals("-Y")
                && axes.get("up_axis").getAsString().equals("+Z")
                && axes.get("capture_caster_yaw_at_start").getAsBoolean()
                && !axes.get("character_follows_camera").getAsBoolean(), "fixed caster-local axes");
        var position = contract.getAsJsonObject("target").getAsJsonArray("local_position");
        require(position.size() == 3, "target position");
        Point target = new Point(position.get(0).getAsDouble(), position.get(1).getAsDouble(), position.get(2).getAsDouble());
        require(Double.isFinite(target.x) && Double.isFinite(target.y) && Double.isFinite(target.z), "finite target");
        JsonObject evaluation = contract.getAsJsonObject("evaluation");
        require(evaluation.get("mode").getAsString().equals("linear polar parameters, then compute Cartesian position and LookAt")
                && evaluation.get("yaw").getAsString().equals("unwrapped degrees, no shortest-path wrap"), "linear unwrapped polar evaluation");
        double elevation = Math.toRadians(number(evaluation, "elevation_degrees"));
        require(Math.abs(elevation) < Math.PI / 2, "camera elevation");
        JsonObject camera = contract.getAsJsonObject("camera");
        double lens = number(camera, "lens_mm"), sensor = number(camera, "sensor_width_mm");
        require(lens > 0 && sensor > 0, "positive lens and sensor");
        var source = contract.getAsJsonArray("segments");
        require(source.size() == 4, "four camera phases");
        int[] boundaries = {0, 4, 36, 46, 50};
        String[] phases = {"cut_in", "orbit_360", "dolly_in", "hold"};
        List<Segment> segments = new ArrayList<>();
        for (int i = 0; i < source.size(); i++) {
            JsonObject data = source.get(i).getAsJsonObject();
            require(number(data, "start_tick") == boundaries[i] && number(data, "end_tick") == boundaries[i + 1]
                    && data.get("phase").getAsString().equals(phases[i]), "phase boundaries");
            Segment segment = new Segment(boundaries[i], boundaries[i + 1], number(data, "radius_start_m"),
                    number(data, "radius_end_m"), number(data, "yaw_start_degrees"), number(data, "yaw_end_degrees"));
            require(segment.fromRadius > 0 && segment.toRadius > 0, "positive camera radius");
            if (i > 0) {
                Segment previous = segments.get(i - 1);
                require(previous.toRadius == segment.fromRadius && previous.toYaw == segment.fromYaw, "continuous polar phases");
            }
            segments.add(segment);
        }
        require(segments.get(1).toYaw - segments.get(1).fromYaw == 360, "full unwrapped orbit");
        return new DimensionCutCameraSpec(target, elevation, lens, sensor, segments);
    }

    Polar polar(double tick) {
        require(Double.isFinite(tick), "finite sample time");
        tick = Math.clamp(tick, 0, 50);
        for (Segment segment : segments) {
            if (tick <= segment.end) {
                double fraction = (tick - segment.start) / (segment.end - segment.start);
                return new Polar(lerp(segment.fromRadius, segment.toRadius, fraction), lerp(segment.fromYaw, segment.toYaw, fraction));
            }
        }
        throw new IllegalStateException("Unreachable camera endpoint");
    }

    Point position(double tick) {
        Polar polar = polar(tick);
        double yaw = Math.toRadians(polar.yawDegrees);
        return new Point(target.x + polar.radius * Math.sin(yaw) * Math.cos(elevation),
                target.y - polar.radius * Math.cos(yaw) * Math.cos(elevation), target.z + polar.radius * Math.sin(elevation));
    }

    Point target() { return target; }

    // Blender's 36mm sensor is horizontal; Minecraft's projection takes a vertical FOV.
    double verticalFov(double aspect) {
        require(Double.isFinite(aspect) && aspect > 0, "positive viewport aspect");
        return Math.toDegrees(2 * Math.atan(sensorWidth / (2 * lens * aspect)));
    }

    private static double number(JsonObject data, String key) {
        double value = data.get(key).getAsDouble();
        require(Double.isFinite(value), "finite " + key);
        return value;
    }
    private static double lerp(double from, double to, double fraction) {
        return fraction <= 0 ? from : fraction >= 1 ? to : from + (to - from) * fraction;
    }
    private static void require(boolean condition, String description) {
        if (!condition) throw new IllegalArgumentException("N12 camera requires " + description);
    }
}
