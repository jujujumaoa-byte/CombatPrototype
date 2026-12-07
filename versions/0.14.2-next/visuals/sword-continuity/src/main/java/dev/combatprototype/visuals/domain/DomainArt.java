package dev.combatprototype.visuals.domain;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.logging.LogUtils;
import dev.combatprototype.network.DomainVisualPayload;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

@EventBusSubscriber(modid = DomainArt.MOD, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
final class DomainArt {
    static final String MOD = "combatprototype_visuals";
    static final String ASSET_NAMESPACE = "combatprototype_domains";
    static final ResourceLocation NEBULA = id("textures/nebula_density.png");
    static final ResourceLocation ECLIPSE = id("textures/eclipse_mask.png");
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();
    static ShaderInstance volume;
    static Meshes meshes = new Meshes(List.of(), List.of(), null);

    record Face(Vec3 first, Vec3 second, Vec3 third, Vec3 center, double hash) {}
    record Meshes(List<Face> shell, List<Face> wheel, Ink ink) {}
    record Ink(int width, int height, byte[] pixels) {
        double sample(double u, double v) {
            double x = u * width, y = v * height;
            int left = (int) Math.floor(x), top = (int) Math.floor(y);
            double xf = x - left, yf = y - top;
            double upper = pixel(left, top) * (1 - xf) + pixel(left + 1, top) * xf;
            double lower = pixel(left, top + 1) * (1 - xf) + pixel(left + 1, top + 1) * xf;
            return (upper * (1 - yf) + lower * yf) / 255;
        }

        private int pixel(int x, int y) { return Byte.toUnsignedInt(pixels[Math.floorMod(x, width) + Math.floorMod(y, height) * width]); }
    }

    static ResourceLocation id(String name) { return ResourceLocation.fromNamespaceAndPath(ASSET_NAMESPACE, name); }

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        DomainVisualPayload.clientReceiver = DomainPresentation::receive;
    }

    @SubscribeEvent public static void shaders(RegisterShadersEvent event) {
        volume = null;
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(), id("domain_volume"), DefaultVertexFormat.POSITION),
                    shader -> volume = shader);
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("Domain depth shader unavailable. Using the mesh and fog fallback.", error);
        }
    }

    @SubscribeEvent public static void assets(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new SimplePreparableReloadListener<Meshes>() {
            @Override protected Meshes prepare(ResourceManager manager, ProfilerFiller profiler) {
                return new Meshes(readMesh(manager, "domain_shell_unit"), readMesh(manager, "warden_wheel"), readInk(manager));
            }

            @Override protected void apply(Meshes loaded, ResourceManager manager, ProfilerFiller profiler) {
                meshes = loaded;
                DomainCompositor.resourceReloaded();
                DomainAudio.resourceReloaded();
            }
        });
    }

    private static List<Face> readMesh(ResourceManager manager, String name) {
        var vertices = new ArrayList<Vec3>();
        var faces = new ArrayList<Face>();
        try (var input = manager.open(id("models/" + name + ".obj"));
             var lines = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            for (String line; (line = lines.readLine()) != null;) {
                if (line.startsWith("v ")) {
                    var xyz = line.trim().split("\\s+");
                    Vec3 vertex = new Vec3(Double.parseDouble(xyz[1]), Double.parseDouble(xyz[2]), Double.parseDouble(xyz[3]));
                    if (!Double.isFinite(vertex.lengthSqr()) || vertex.lengthSqr() > 4 || vertices.size() >= 8192)
                        throw new IOException("Vertex outside the bounds of the unit mesh");
                    vertices.add(vertex);
                } else if (line.startsWith("f ")) {
                    var indices = line.trim().split("\\s+");
                    Vec3 first = vertex(vertices, indices[1]);
                    for (int i = 2; i + 1 < indices.length; i++) {
                        if (faces.size() >= 16384) throw new IOException("Domain mesh has too many faces");
                        Vec3 second = vertex(vertices, indices[i]);
                        Vec3 third = vertex(vertices, indices[i + 1]);
                        Vec3 center = first.add(second).add(third).scale(1.0 / 3);
                        long mixed = (long) Math.floor(center.x * 23) * 73856093L ^ (long) Math.floor(center.y * 19) * 19349663L
                                ^ (long) Math.floor(center.z * 21) * 83492791L;
                        faces.add(new Face(first, second, third, center, (mixed & 0xffff) / 65535.0));
                    }
                }
            }
            if (faces.isEmpty()) throw new IOException("Domain mesh contains no faces");
            return List.copyOf(faces);
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("Unable to read domain model {}", name, error);
            return List.of();
        }
    }

    private static Vec3 vertex(List<Vec3> vertices, String token) {
        int slash = token.indexOf('/');
        int index = Integer.parseInt(slash < 0 ? token : token.substring(0, slash));
        return vertices.get(index < 0 ? vertices.size() + index : index - 1);
    }

    private static Ink readInk(ResourceManager manager) {
        try (var data = manager.open(id("textures/ink_flow.png")); var image = NativeImage.read(data)) {
            int width = image.getWidth(), height = image.getHeight();
            if (width > 1024 || height > 1024) throw new IOException("Ink mask exceeds 1024 pixels");
            byte[] pixels = new byte[width * height];
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++)
                pixels[x + y * width] = (byte) image.getPixelRGBA(x, y);
            return new Ink(width, height, pixels);
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("Unable to read the domain ink mask", error);
            return null;
        }
    }

    private DomainArt() {}
}
