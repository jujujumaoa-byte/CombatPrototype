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
        return vertex.clear ? (int) (70 * DomainPresentation.smooth((growth - vertex.onset) / .32)) : 0;
    }

    private record Limb(Vec3 from,Vec3 to,double width,double tip,int color,double onset) {}
    private static final WeakHashMap<DomainPresentation.Scene,List<Limb>> BRANCHES=new WeakHashMap<>();
    static void crown(DomainPresentation.Scene scene,Vec3 eye,double growth,Painter paint){
        if(growth<=0)return;
        var level=Minecraft.getInstance().level;
        for(var branch:BRANCHES.computeIfAbsent(scene,s->branches(level,s))){
            double t=DomainPresentation.smooth((growth-branch.onset)/.26);if(t<=0)continue;
            Vec3 a=branch.from.subtract(eye),b=branch.from.lerp(branch.to,t).subtract(eye),dir=b.subtract(a).normalize();
            Vec3 n=dir.cross(Math.abs(dir.y)>.96?new Vec3(1,0,0):new Vec3(0,1,0)).normalize(),v=dir.cross(n);
            for(int k=0;k<7;k++){
                double angle=k*Math.PI*2/7,other=(k+1)*Math.PI*2/7;
                Vec3 u=n.scale(Math.cos(angle)).add(v.scale(Math.sin(angle)));
                Vec3 w=n.scale(Math.cos(other)).add(v.scale(Math.sin(other)));
                int col=branch.color;
                if(k==2||k==3)col=net.minecraft.util.FastColor.ARGB32.lerp(.52f,0xff071a24,0xff000000|col);
                Vec3 x=a.add(u.scale(branch.width)),y=a.add(w.scale(branch.width));
                Vec3 z=b.add(w.scale(branch.tip)),end=b.add(u.scale(branch.tip));
                paint.face(x,y,z,col,255);paint.face(x,z,end,col,255);
            }
        }
    }
    private static List<Limb> branches(ClientLevel level,DomainPresentation.Scene scene){
        var root=scene.state().focus();Vec3 back=root.subtract(scene.state().center()).multiply(1,0,1).normalize();
        if(back.lengthSqr()<.1)back=new Vec3(0,0,1);
        Vec3 side=new Vec3(back.z,0,-back.x);
        Vec3 base=root.add(back.scale(1.22)).add(0,.12,0);
        var result=new ArrayList<Limb>();
        var fork=base.add(back.scale(.3)).add(0,2.48,0);
        for(int j=-2;j<=2;j++){
            var foot=base.add(side.scale(j*1.03)).add(back.scale(.12*j*j));
            var knee=base.add(side.scale(j*.50)).add(0,.85+.10*(2-Math.abs(j)),0);
            limb(level,result,foot,knee,.24,.25,0x28545A,0);
            limb(level,result,knee,fork.add(side.scale(j*.22)),.27,.20,Math.abs(j)<2?0x8FE3E5:0x548F93,.07);
        }
        for(int j=-4;j<=4;j++){
            double bias=Math.sin(j*2.31);
            var start=fork.add(side.scale(j*.12)).add(0,-Math.abs(j)*.12,0);
            var mid=fork.add(side.scale(j*.55+.16*bias)).add(back.scale(.3+.23*Math.abs(j))).add(0,1.18+.26*bias,0);
            var top=fork.add(side.scale(j*.98+.33*bias)).add(back.scale(.9+.12*j*j)).add(0,3.60-.21*Math.abs(j)+.36*bias,0);
            limb(level,result,start,mid,.22,.145,Math.abs(j)<2?0x78BFC1:0x4C9295,.16);
            limb(level,result,mid,top,.145,.065,0x3A737B,.32);
            for(int dir:new int[]{-1,1}){
                var joint=mid.lerp(top,.55);var spur=joint.add(side.scale(dir*(.58+.14*Math.abs(j)))).add(0,1.23,0).add(back.scale(dir*.39));
                limb(level,result,joint,spur,.081,.034,0x39636B,.49);
                limb(level,result,spur,spur.add(side.scale(dir*.44)).add(0,.78+.22*bias,0),.036,.007,0x274952,.61);
            }
            limb(level,result,top,top.add(side.scale(.33*bias)).add(0,1.03,0),.068,.007,0x24444C,.65);
        }
        return List.copyOf(result);
    }
    private static void limb(ClientLevel level,List<Limb> limbs,Vec3 a,Vec3 b,double width,double tip,int color,double onset){
        if(!level.getBlockState(net.minecraft.core.BlockPos.containing(a)).getCollisionShape(level,net.minecraft.core.BlockPos.containing(a)).isEmpty())return;
        var hit=ray(level,a,b);
        if(hit.getType()!=HitResult.Type.MISS)b=hit.getLocation().lerp(a,.02);
        if(a.distanceToSqr(b)<=.01)return;
        Vec3 curve=b.subtract(a);double span=curve.length();
        Vec3 bow=new Vec3(curve.z,0,-curve.x).normalize().scale(.105*span*Math.sin(1.74+a.x*1.64+a.z*.79));
        Vec3 last=a;double start=width;
        for(int k=1;k<=3;k++){
            double u=k/3.0;
            Vec3 next=a.lerp(b,u).add(bow.scale(Math.sin(Math.PI*u))).add(0,-.07*span*Math.sin(Math.PI*u),0);
            double end=width+(tip-width)*u;
            limbs.add(new Limb(last,next,start,end,color,onset+(k-1)*.034));last=next;start=end;
        }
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
