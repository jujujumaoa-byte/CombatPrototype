package dev.combatprototype.client.bodyslam;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import org.joml.Vector3f;

/** Bends the existing cuboid arm and sleeve with their original UVs, including slim skins. */
public final class BodyslamElbows {
    private record Vertex(float x, float y, float z, float u, float v, float nx, float ny, float nz) {
        Vertex to(Vertex b, float t) {
            return new Vertex(Mth.lerp(t, x, b.x), Mth.lerp(t, y, b.y), Mth.lerp(t, z, b.z),
                    Mth.lerp(t, u, b.u), Mth.lerp(t, v, b.v), nx, ny, nz);
        }
    }
    private record Mesh(float center, List<Vertex> vertices) {}
    private static final Mesh UNSUPPORTED = new Mesh(0, List.of());
    private static final Map<ModelPart, Mesh> MESHES = new WeakHashMap<>();
    private static final float BAND_START = 1.2F / 16, BAND_END = 6.8F / 16;

    public static boolean draw(ModelPart part, float degrees, PoseStack stack, VertexConsumer out, int light, int overlay, int tint) {
        if (Math.abs(degrees) < .1F) return false;
        if (!part.visible || part.skipDraw) return true;
        Mesh mesh = MESHES.computeIfAbsent(part, BodyslamElbows::bake);
        if (mesh == UNSUPPORTED) return false;
        float angle = degrees * Mth.DEG_TO_RAD;
        float radius = (BAND_END - BAND_START) / angle;
        var point = new Vector3f();
        var normal = new Vector3f();
        stack.pushPose();
        part.translateAndRotate(stack);
        var pose = stack.last();
        for (Vertex v : mesh.vertices) {
            float theta = angle * Mth.clamp((v.y - BAND_START) / (BAND_END - BAND_START), 0F, 1F);
            float cosine = Mth.cos(theta), sine = Mth.sin(theta);
            float tail = Math.max(0, v.y - BAND_END), across = v.x - mesh.center;
            // A round transition between rigid upper arm and forearm closes the inside of the elbow.
            float x = mesh.center + (cosine - 1) * radius - sine * tail + cosine * across;
            float y = Math.min(BAND_START, v.y) + sine * radius + cosine * tail + sine * across;
            pose.pose().transformPosition(x, y, v.z, point);
            pose.transformNormal(v.nx * cosine - v.ny * sine, v.nx * sine + v.ny * cosine, v.nz, normal);
            out.addVertex(point.x, point.y, point.z, tint, v.u, v.v, overlay, light, normal.x, normal.y, normal.z);
        }
        stack.popPose();
        return true;
    }

    private static Mesh bake(ModelPart part) {
        var cubes = new ArrayList<ModelPart.Cube>();
        part.visit(new PoseStack(), (pose, path, index, cube) -> { if (path.isEmpty()) cubes.add(cube); });
        // This deformation is for the native single-cube arm, not replacement geometry from another mod.
        if (cubes.size() != 1 || part.getAllParts().limit(2).count() != 1) return UNSUPPORTED;
        var cube = cubes.getFirst();
        if (cube.minY / 16 >= BAND_START || cube.maxY / 16 <= BAND_END) return UNSUPPORTED;
        var raw = new Collector();
        cube.compile(new PoseStack().last(), raw, 0, 0, -1);
        var result = new ArrayList<Vertex>();
        for (int i = 0; i < raw.vertices.size(); i += 4) {
            var face = raw.vertices.subList(i, i + 4);
            float low = face.stream().map(Vertex::y).min(Float::compare).orElseThrow();
            float high = face.stream().map(Vertex::y).max(Float::compare).orElseThrow();
            if (high <= low || low >= BAND_START || high <= BAND_END) {
                result.addAll(face);
                continue;
            }
            float width = BAND_END - BAND_START;
            float[] cuts = {low, BAND_START, BAND_START + width / 3, BAND_END - width / 3, BAND_END, high};
            for (int band = 1; band < cuts.length; band++) {
                for (Vertex v : face) {
                    Vertex opposite = face.stream().filter(w -> w.x == v.x && w.z == v.z && w.y != v.y).findFirst().orElseThrow();
                    float y = v.y == low ? cuts[band - 1] : cuts[band];
                    result.add(v.to(opposite, (y - v.y) / (opposite.y - v.y)));
                }
            }
        }
        return new Mesh((cube.minX + cube.maxX) / 32, List.copyOf(result));
    }

    private static final class Collector implements VertexConsumer {
        final List<Vertex> vertices = new ArrayList<>(24);
        @Override public void addVertex(float x, float y, float z, int color, float u, float v, int overlay, int light,
                                        float nx, float ny, float nz) { vertices.add(new Vertex(x, y, z, u, v, nx, ny, nz)); }
        @Override public VertexConsumer addVertex(float x, float y, float z) { throw new UnsupportedOperationException(); }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { throw new UnsupportedOperationException(); }
        @Override public VertexConsumer setUv(float u, float v) { throw new UnsupportedOperationException(); }
        @Override public VertexConsumer setUv1(int u, int v) { throw new UnsupportedOperationException(); }
        @Override public VertexConsumer setUv2(int u, int v) { throw new UnsupportedOperationException(); }
        @Override public VertexConsumer setNormal(float x, float y, float z) { throw new UnsupportedOperationException(); }
    }

    private BodyslamElbows() {}
}
