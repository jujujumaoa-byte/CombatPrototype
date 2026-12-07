package dev.combatprototype.attack;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.common.NeoForge;

/** Notification after a resolved contact. There is no combat-side listener or reply. */
public final class ContactCue extends Event {
    public enum Kind { JAB, BLOCK, PARRY, CLEAVE, HEAD, GROUND, WALL, CHARGED }
    public final ServerPlayer actor;
    public final Entity target;
    public final Kind kind;
    public final Vec3 point;
    public final float yaw;
    public final boolean enhanced;
    private ContactCue(ServerPlayer actor, Entity target, Kind kind, Vec3 point, float yaw, boolean enhanced) {
        this.actor=actor; this.target=target; this.kind=kind; this.point=point; this.yaw=yaw; this.enhanced=enhanced;
    }
    public static void emit(ServerPlayer actor, Entity target, Kind kind, Vec3 at, float yaw, boolean enhanced) {
        NeoForge.EVENT_BUS.post(new ContactCue(actor,target,kind,at,yaw,enhanced));
    }
    public static Vec3 surface(Entity target, Entity actor) {
        Vec3 center=target.getBoundingBox().getCenter();
        Vec3 direction=actor.getEyePosition().subtract(center).normalize();
        double half=target.getBbWidth()*.5;
        double reach=Math.min(half/Math.max(.001,Math.abs(direction.x)),half/Math.max(.001,Math.abs(direction.z)));
        reach=Math.min(reach,target.getBbHeight()*.5/Math.max(.001,Math.abs(direction.y)));
        return center.add(direction.scale(reach+.016));
    }
    public static Vec3 jabPoint(ServerPlayer actor,Entity victim,float yaw){
        Vec3 forward=Vec3.directionFromRotation(0,yaw);
        double side=actor.getMainArm()==net.minecraft.world.entity.HumanoidArm.RIGHT?1:-1;
        Vec3 wrist=actor.position().add(-forward.z*.24*side,actor.getBbHeight()*.65,forward.x*.24*side);
        var box=victim.getBoundingBox();
        return new Vec3(Math.clamp(wrist.x,box.minX,box.maxX),Math.clamp(wrist.y,box.minY,box.maxY),
                Math.clamp(wrist.z,box.minZ,box.maxZ));
    }
    public static void guard(ServerPlayer player, net.minecraft.world.damagesource.DamageSource source, boolean perfect) {
        Entity other=source.getDirectEntity();
        Vec3 from=source.getSourcePosition();
        Vec3 forward=from==null?player.getLookAngle():from.subtract(player.position()).multiply(1,0,1).normalize();
        if(forward.horizontalDistanceSqr()<.001)forward=player.getLookAngle();
        Vec3 at=player.position().add(0,player.getBbHeight()*.68,0).add(forward.scale(.51));
        emit(player,other,perfect?Kind.PARRY:Kind.BLOCK,at,player.getYRot(),false);
    }
}
