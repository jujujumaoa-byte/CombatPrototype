package dev.combatprototype.visuals.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class GardenCanopy {
    static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(
            DomainArt.MOD, "textures/domain/v21_garden_canopy.png");

    interface Painter { void face(Vec3 first, Vec3 second, Vec3 third, int color, int alpha); }
    interface InkPainter { void vertex(Vec3 position, float u, float v, int alpha); }

    private record FloorPanel(Vec3 left, Vec3 right, Vec3 endRight, Vec3 endLeft, int color, int alpha) {}
    private record InkVertex(Vec3 position, float u, float v, double onset, boolean clear) {}
    private record Layer(Vec3 center, InkVertex[][] mesh, boolean detail) {}

    private static final int COLUMNS = 24, ROWS = 12, TILE_HEIGHT = 384, ATLAS_HEIGHT = 1152;
    private static final double ROOT_U = .59, ROOT_V = .79;
    private static final WeakHashMap<DomainPresentation.Scene, List<FloorPanel>> FLOOR = new WeakHashMap<>();
    private static final WeakHashMap<DomainPresentation.Scene, List<Layer>> CANOPY = new WeakHashMap<>();

    static void drawFloor(DomainPresentation.Scene scene, Vec3 eye, double floor, Painter painter) {
        var level = Minecraft.getInstance().level;
        if (level == null || floor <= 0) return;
        for (var panel : FLOOR.computeIfAbsent(scene, key -> floorShape(level, key))) {
            int alpha = (int) (panel.alpha * floor);
            if (alpha < 2) continue;
            Vec3 left = panel.left.subtract(eye), right = panel.right.subtract(eye);
            Vec3 tip = panel.endRight.subtract(eye), end = panel.endLeft.subtract(eye);
            painter.face(left, right, tip, panel.color, alpha);
            painter.face(left, tip, end, panel.color, alpha);
        }
    }

    static void drawInk(DomainPresentation.Scene scene, Vec3 eye, double growth, double detail, InkPainter painter) {
        var level = Minecraft.getInstance().level;
        if (level == null || growth <= 0) return;
        var layers = new ArrayList<>(CANOPY.computeIfAbsent(scene, key -> canopyShape(level, key)));
        layers.sort(Comparator.comparingDouble((Layer layer) -> layer.center.distanceToSqr(eye)).reversed());
        for (var layer : layers) {
            if (layer.detail && detail < .35) continue;
            for (int y = 0; y < ROWS; y++) {
                for (int x = 0; x < COLUMNS; x++) {
                    InkVertex a = layer.mesh[y][x], b = layer.mesh[y][x + 1];
                    InkVertex c = layer.mesh[y + 1][x + 1], d = layer.mesh[y + 1][x];
                    paint(a, b, c, eye, growth, painter);
                    paint(a, c, d, eye, growth, painter);
                }
            }
        }
    }

    private static void paint(InkVertex a, InkVertex b, InkVertex c, Vec3 eye, double growth, InkPainter painter) {
        int first = opacity(a, growth), second = opacity(b, growth), third = opacity(c, growth);
        if ((first | second | third) == 0) return;
        painter.vertex(a.position.subtract(eye), a.u, a.v, first);
        painter.vertex(b.position.subtract(eye), b.u, b.v, second);
        painter.vertex(c.position.subtract(eye), c.u, c.v, third);
    }

    private static int opacity(InkVertex vertex, double growth) {
        return vertex.clear ? (int) (255 * DomainPresentation.smooth((growth - vertex.onset) / .32)) : 0;
    }

    private static List<Layer> canopyShape(ClientLevel level, DomainPresentation.Scene scene) {
        Vec3 spawn = scene.state().focus();
        double radius = scene.state().radius();
        Vec3 back = spawn.subtract(scene.state().center()).multiply(1, 0, 1).normalize();
        if (back.lengthSqr() < .1) back = new Vec3(0, 0, -1);
        Vec3 side = new Vec3(back.z, 0, -back.x);
        Vec3 shoulder = spawn.add(0, 2.2, 0);
        var layers = new ArrayList<Layer>(3);
        for (int tile = 0; tile < 3; tile++) {
            // The atlas holds far branches, the lit root, then the nearer dark remnants.
            Vec3 root = shoulder.add(side.scale(radius * .045)).add(back.scale(radius * (.19 - tile * .05)));
            if (ray(level, shoulder, root).getType() == HitResult.Type.BLOCK) continue;
            var mesh = new InkVertex[ROWS + 1][COLUMNS + 1];
            for (int y = 0; y <= ROWS; y++) {
                double v = (double) y / ROWS;
                double up = (ROOT_V - v) * radius * .56;
                for (int x = 0; x <= COLUMNS; x++) {
                    double u = (double) x / COLUMNS;
                    double across = (u - ROOT_U) * radius * .96;
                    // Wings recede with height and curl away from the root at either side.
                    double curve = radius * (.30 * Math.pow(u - ROOT_U, 2) + .10 * (ROOT_V - v));
                    Vec3 point = root.add(side.scale(across)).add(0, up, 0).add(back.scale(curve));
                    var hit = ray(level, root, point);
                    boolean clear = hit.getType() == HitResult.Type.MISS;
                    if (!clear) point = hit.getLocation().lerp(root, .005);
                    double onset = Math.min(.66, Math.hypot((u - ROOT_U) * 1.25, (v - ROOT_V) * .81));
                    float texV = (float) ((tile * TILE_HEIGHT + .5 + v * (TILE_HEIGHT - 1)) / ATLAS_HEIGHT);
                    mesh[y][x] = new InkVertex(point, (float) u, texV, onset, clear);
                }
            }
            layers.add(new Layer(root, mesh, tile == 2));
        }
        return List.copyOf(layers);
    }

    private static List<FloorPanel> floorShape(ClientLevel level, DomainPresentation.Scene scene) {
        var panels = new ArrayList<FloorPanel>();
        var center = scene.state().center();
        double radius = scene.state().radius();
        int reach=(int)(radius*.84);
        for(int dx=-reach;dx<=reach;dx++) for(int dz=-reach;dz<=reach;dz++) {
            if(dx*dx+dz*dz>reach*reach) continue;
            double x=Math.floor(center.x)+dx+.5, z=Math.floor(center.z)+dz+.5;
            Vec3 sample=new Vec3(x,center.y+2.7,z);
            var hit=ray(level,sample,sample.add(0,-6,0));
            if(hit.getType()!=HitResult.Type.BLOCK || hit.getDirection()!=net.minecraft.core.Direction.UP) continue;
            var block=hit.getBlockPos();
            var shape=level.getBlockState(block).getCollisionShape(level,block);
            for(var box:shape.toAabbs()) {
                double height=block.getY()+box.maxY+.009;
                Vec3 first=new Vec3(block.getX()+box.minX,height,block.getZ()+box.minZ);
                Vec3 across=new Vec3(box.getXsize(),0,0), along=new Vec3(0,0,box.getZsize());
                int shade=Math.floorMod(dx*31+dz*47+dx*dz,5);
                panels.add(new FloorPanel(first,first.add(across),first.add(across).add(along),first.add(along),shade<2?0x141624:0x202337,82+shade*5));
                if(Math.abs(dz - Math.round(2*Math.sin(dx*.53))-4)==0 || dz+5==Math.floorDiv(dx,3)) {
                    Vec3 seam=first.add(0,.006,box.getZsize()*.38);
                    panels.add(new FloorPanel(seam,seam.add(0,0,.025),seam.add(across).add(0,0,.055),seam.add(across),0x612B43,111));
                }
            }
        }
        return List.copyOf(panels);
    }
    private static net.minecraft.world.phys.BlockHitResult ray(ClientLevel level,Vec3 from,Vec3 to) {
        return level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,Minecraft.getInstance().player));
    }
    private GardenCanopy() {}
}
