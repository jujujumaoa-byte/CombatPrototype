package dev.combatprototype.finisher;

import dev.combatprototype.defense.SafeDodge;
import dev.combatprototype.defense.TimeStopManager;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Short horizontal routes around the actual target body; no chunk loading or unconditional teleport. */
public final class FinisherPathPlanner {
    public record Path(List<Vec3> points, double length) {
        public Path { points = List.copyOf(points); }
        public Vec3 at(double progress) {
            double remaining = Math.clamp(progress, 0, 1) * length;
            for (int i=1;i<points.size();i++) {
                Vec3 from=points.get(i-1),to=points.get(i);double d=from.distanceTo(to);
                if(remaining<=d)return from.lerp(to,d<1.0E-8?1:remaining/d);remaining-=d;
            }
            return points.getLast();
        }
    }
    public static Path plan(ServerPlayer player, LivingEntity target, TimeStopManager.Snapshot stop) {
        Vec3 start=player.position(); var body=target.getBoundingBox();
        Vec3 back=target.position().subtract(start).multiply(1,0,1).normalize();
        if(back.lengthSqr()<.01)back=Vec3.directionFromRotation(0,player.getYRot());
        double pad=player.getBbWidth()/2.0+.35;
        Path best=null;
        for(double distance:new double[]{2.5,2.25,2.75,2,3}) {
            Vec3 end=new Vec3(target.getX()+back.x*distance,start.y,target.getZ()+back.z*distance);
            if(!safeLanding(player,end)||!inside(stop,end))continue;
            var routes=new ArrayList<List<Vec3>>();routes.add(List.of(start,end));
            for(double x:new double[]{body.minX-pad,body.maxX+pad})routes.add(List.of(start,new Vec3(x,start.y,start.z),new Vec3(x,start.y,end.z),end));
            for(double z:new double[]{body.minZ-pad,body.maxZ+pad})routes.add(List.of(start,new Vec3(start.x,start.y,z),new Vec3(end.x,start.y,z),end));
            for(var route:routes) {
                boolean valid=true;double length=0;
                for(int i=1;i<route.size();i++) {
                    Vec3 from=route.get(i-1),to=route.get(i);double segment=from.distanceTo(to);length+=segment;
                    if(length>32||!inside(stop,to)||SafeDodge.crossesBody(player,from,to,body)
                            ||!segmentClear(player,from,to)) {valid=false;break;}
                }
                if(valid&&length>.1&&(best==null||length<best.length()))best=new Path(route,length);
            }
            // Prefer the midpoint of the two-to-three-block landing band if a safe route exists; shorter fallbacks are spatial safety only.
            if(best!=null)return best;
        }
        return null;
    }
    public static boolean segmentClear(ServerPlayer p,Vec3 from,Vec3 to) {
        if(SafeDodge.destination(p,from,to.subtract(from)).distanceToSqr(to)>1.0E-8)return false;
        int steps=Math.max(1,(int)Math.ceil(from.distanceTo(to)/.25));
        for(int i=0;i<=steps;i++)if(hazard(p,from.lerp(to,i/(double)steps)))return false;
        return true;
    }
    private static boolean inside(TimeStopManager.Snapshot stop,Vec3 at){return stop==null||stop.center().distanceToSqr(at)<=stop.radius()*stop.radius();}
    private static boolean safeLanding(ServerPlayer p,Vec3 end) {
        var box=p.getBoundingBox().move(end.subtract(p.position()));
        if(!p.level().getWorldBorder().isWithinBounds(box)||!p.level().noCollision(p,box)||hazard(p,end))return false;
        double r=p.getBbWidth()*.45;
        for(double x:new double[]{end.x-r,end.x+r})for(double z:new double[]{end.z-r,end.z+r}) {
            BlockPos floor=BlockPos.containing(x,end.y-.05,z);
            if(!p.level().hasChunkAt(floor)||p.level().getBlockState(floor).getCollisionShape(p.level(),floor).isEmpty()
                    ||!p.level().getFluidState(floor).isEmpty())return false;
        }
        return true;
    }
    private static boolean hazard(ServerPlayer p,Vec3 at) {
        for(int y=-1;y<=1;y++) {
            BlockPos pos=BlockPos.containing(at).offset(0,y,0);
            if(!p.level().hasChunkAt(pos))return true;
            var s=p.level().getBlockState(pos);
            if(s.is(Blocks.LAVA)||s.is(Blocks.FIRE)||s.is(Blocks.SOUL_FIRE)||s.is(Blocks.CACTUS)||s.is(Blocks.MAGMA_BLOCK)
                    ||s.is(Blocks.CAMPFIRE)||s.is(Blocks.SOUL_CAMPFIRE)||s.is(Blocks.SWEET_BERRY_BUSH)||s.is(Blocks.POWDER_SNOW))return true;
        }
        return false;
    }
    private FinisherPathPlanner() {}
}
