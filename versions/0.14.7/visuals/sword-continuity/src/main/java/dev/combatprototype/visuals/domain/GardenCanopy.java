package dev.combatprototype.visuals.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class GardenCanopy {
    interface Painter { void face(Vec3 first, Vec3 second, Vec3 third, int color, int alpha); }
    private record Panel(Vec3 left, Vec3 right, Vec3 endRight, Vec3 endLeft, int color, int alpha, double onset, boolean detail) {}
    private static final WeakHashMap<DomainPresentation.Scene,List<Panel>> CACHE = new WeakHashMap<>();

    static void draw(DomainPresentation.Scene scene, Vec3 eye, double growth, double floor, double detail, Painter painter) {
        for (var panel : CACHE.computeIfAbsent(scene, GardenCanopy::shape)) {
            if (panel.detail && detail < .35) continue;
            double reveal = panel.onset < 0 ? floor : Math.clamp((growth - panel.onset) * 3.8, 0, 1);
            int alpha = (int)(panel.alpha * reveal);
            if (alpha < 2) continue;
            Vec3 left = panel.left.subtract(eye), right = panel.right.subtract(eye);
            Vec3 tip = panel.endRight.subtract(eye), end = panel.endLeft.subtract(eye);
            painter.face(left, right, tip, panel.color, alpha);
            painter.face(left, tip, end, panel.color, alpha);
        }
    }

    private static List<Panel> shape(DomainPresentation.Scene scene) {
        var level = Minecraft.getInstance().level;
        if (level == null) return List.of();
        var panels = new ArrayList<Panel>();
        var center = scene.state().center();
        double radius = scene.state().radius();
        Vec3 spawn = scene.state().focus();
        Vec3 back = spawn.subtract(center).multiply(1,0,1).normalize();
        if (back.lengthSqr() < .1) back = new Vec3(0,0,-1);
        Vec3 side = new Vec3(back.z, 0, -back.x);
        Vec3 shoulder = spawn.add(0,2.2,0);
        Vec3 root = clip(level, shoulder, shoulder.add(back.scale(radius*.12)).add(0,radius*.038,0));
        double[][][] paths = {
                {{-.045,.09,.05},{-.22,.15,.08},{-.33,.25,.15},{-.50,.29,.20},{-.64,.38,.18}},
                {{.025,.12,.075},{.11,.24,.12},{.08,.35,.18},{.17,.48,.19},{.16,.62,.23}},
                {{.09,.045,.04},{.20,.105,.07},{.31,.11,.13},{.39,.21,.15},{.55,.24,.25}}};
        for (int limb=0;limb<paths.length;limb++) {
            Vec3 previous=root;
            Vec3[] knots=new Vec3[paths[limb].length+1];
            knots[0]=root;
            for(int index=1;index<knots.length;index++){
                var point=paths[limb][index-1];
                knots[index]=root.add(side.scale(point[0]*radius)).add(0,point[1]*radius,0).add(back.scale(point[2]*radius));
            }
            for(int segment=0;segment<paths[limb].length;segment++) {
                Vec3 planned=knots[segment+1];
                double width=radius*(.048-segment*.0065)*(limb==1?1:.82);
                double onset=.12*segment;
                Vec3 entry=knots[segment+1].subtract(knots[Math.max(0,segment-1)]).scale(.48);
                Vec3 exit=knots[Math.min(knots.length-1,segment+2)].subtract(knots[segment]).scale(.48);
                boolean stopped=false;
                for(int part=1;part<=6;part++){
                    double progress=part/6d, square=progress*progress, cube=square*progress;
                    Vec3 step=knots[segment].scale(2*cube-3*square+1).add(entry.scale(cube-2*square+progress))
                            .add(planned.scale(3*square-2*cube)).add(exit.scale(cube-square));
                    Vec3 clipped=clip(level,previous,step);
                    double taper=segment==4?1-progress*.91:1-progress*.18;
                    brush(panels,previous,clipped,back,width*taper,onset+.10*progress,false,limb,segment*6+part-1);
                    previous=clipped;
                    if(clipped.distanceToSqr(step)>.0025){stopped=true;break;}
                }
                if(stopped)break;
                Vec3 next=previous;
                if(segment==1 || segment==3) {
                    double sign=limb==0?-1:1;
                    Vec3 fork=clip(level,next,next.add(side.scale(sign*(segment==1?.12:-.09)*radius)).add(0,radius*(segment==1?.12:.15),0).add(back.scale(-.08*radius)));
                    Vec3 elbow=next.lerp(fork,.58).add(side.scale(sign*width*.42));
                    elbow=clip(level,next,elbow);fork=clip(level,elbow,fork);
                    brush(panels,next,elbow,back,width*.46,onset+.12,true,limb,1);
                    brush(panels,elbow,fork,back,width*.22,onset+.16,true,limb,2);
                }
                previous=next;
            }
        }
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
                panels.add(new Panel(first,first.add(across),first.add(across).add(along),first.add(along),shade<2?0x141624:0x202337,82+shade*5,-1,false));
                if(Math.abs(dz - Math.round(2*Math.sin(dx*.53))-4)==0 || dz+5==Math.floorDiv(dx,3)) {
                    Vec3 seam=first.add(0,.006,box.getZsize()*.38);
                    panels.add(new Panel(seam,seam.add(0,0,.025),seam.add(across).add(0,0,.055),seam.add(across),0x612B43,111,-1,false));
                }
            }
        }
        return panels;
    }
    private static net.minecraft.world.phys.BlockHitResult ray(ClientLevel level,Vec3 from,Vec3 to) {
        return level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,Minecraft.getInstance().player));
    }
    private static Vec3 clip(ClientLevel level,Vec3 from,Vec3 to) {
        var hit=ray(level,from,to);
        return hit.getType()==HitResult.Type.MISS?to:hit.getLocation();
    }
    private static void brush(List<Panel> panels,Vec3 from,Vec3 to,Vec3 back,double width,double onset,boolean fine,int limb,int segment) {
        if(from.distanceToSqr(to)<.005) return;
        Vec3 direction=to.subtract(from).normalize();
        Vec3 across=direction.cross(back).normalize().scale(width);
        if(segment>0 && !fine)from=from.subtract(direction.scale(width*.60));
        double rag=.91+.12*Math.sin(segment*2.94+limb*4.8);
        boolean last=fine?segment==2:segment==29;
        Vec3 low=from.subtract(across.scale(.94)), high=from.add(across), endLow=to.subtract(across.scale(last?.04:rag)), endHigh=to.add(across.scale(last?.07:.92));
        int paint=segment<4?0x4CACC8:limb==1?0x416FAF:0x304D97;
        panels.add(new Panel(low,high,endHigh,endLow,paint,239,onset,fine));
        Vec3 near=back.scale(-.018);
        panels.add(new Panel(low.add(near),from.lerp(low,.43).add(near),to.lerp(endLow,.11).add(near),endLow.add(near),0x182C56,220,onset,fine));
        panels.add(new Panel(from.lerp(high,.46).add(near),high.add(near),endHigh.add(near),to.lerp(endHigh,.78).add(near),segment<4 || limb==1 && segment==13?0x8FE3E5:0x507FB2,225,onset,fine));
        if(!fine && segment%3==1){
            Vec3 shred=high.lerp(endHigh,.58).add(across.scale(.55+.23*Math.sin(segment))).add(direction.scale(width*.9));
            panels.add(new Panel(high,high.lerp(endHigh,.32).add(across.scale(.37)),shred,endHigh,0x355E98,178,onset,true));
        }
        if(!fine){
            Vec3 vein=from.lerp(to,.21).add(across.scale(.16)).add(near.scale(2));
            Vec3 tip=from.lerp(to,.85).add(across.scale(-.09)).add(near.scale(2));
            panels.add(new Panel(vein,vein.add(across.scale(.09)),tip,tip,0x739BAF,146,onset+.05,true));
        }
    }
    private GardenCanopy() {}
}
