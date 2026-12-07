package dev.combatprototype.visuals.client;

import java.util.WeakHashMap;
import net.minecraft.client.model.IronGolemModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.phys.Vec3;

/** Local shoulder deflection over the existing pose of vanilla rigs. */
public final class ContactRecoil {
    private record Touch(long began,boolean left,float angle) {}
    private static final WeakHashMap<LivingEntity,Touch> touches=new WeakHashMap<>();
    private static final WeakHashMap<IronGolem,Long> held=new WeakHashMap<>();
    static void hold(net.minecraft.world.entity.Entity entity,boolean active){
        if(!(entity instanceof IronGolem g))return;
        if(active){touches.remove(g);held.put(g,g.level().getGameTime()+160);}
        else {held.remove(g);touches.remove(g);}
    }
    static void hit(LivingEntity actor,Vec3 at) {
        if(actor instanceof IronGolem g && held.getOrDefault(g,-1L)>=g.level().getGameTime())return;
        Vec3 side=Vec3.directionFromRotation(0,actor.yBodyRot+90);
        touches.put(actor,new Touch(actor.level().getGameTime(),at.subtract(actor.position()).dot(side)>0,.22f));
    }
    static void grab(LivingEntity victim, LivingEntity caster, int index) {
        Vec3 strikeSide=Vec3.directionFromRotation(0,caster.yBodyRot+(index==1?90:-90));
        Vec3 victimLeft=Vec3.directionFromRotation(0,victim.yBodyRot-90);
        touches.put(victim,new Touch(victim.level().getGameTime(),strikeSide.dot(victimLeft)>=0,
                (float)Math.toRadians(index==1?18:20)));
    }
    private static float rotation(LivingEntity actor,Touch hit,float partial){
        float age=actor.level().getGameTime()-hit.began+partial;
        return age<0 || age>=4 ? 0 : hit.angle*(1-Mth.clamp((age-1)/3,0,1));
    }
    public static void golem(IronGolemModel<?> model, IronGolem actor, float partial) {
        var right = model.root().getChild("right_arm");
        var left = model.root().getChild("left_arm");
        // Vanilla resets arm pitch on the shared model, so clear the other axes before adding recoil.
        right.yRot = 0;
        right.zRot = 0;
        left.yRot = 0;
        left.zRot = 0;

        boolean locked = held.getOrDefault(actor, -1L) >= actor.level().getGameTime();
        if (locked) {
            right.setRotation(-.06f, 0, .025f);
            left.setRotation(-.06f, 0, -.025f);
        }
        var hit = touches.get(actor);
        if (hit == null) return;
        float flex = rotation(actor, hit, partial);
        if (flex == 0) {
            touches.remove(actor);
            return;
        }
        var arm = hit.left ? left : right;
        arm.xRot += flex;
        arm.zRot += (hit.left ? -1 : 1) * flex * .67f;
        arm.yRot += (hit.left ? 1 : -1) * flex * .30f;
    }
    public static void player(PlayerModel<?> model,LivingEntity actor,float partial){
        var hit=touches.get(actor);if(hit==null)return;
        var arm=hit.left?model.leftArm:model.rightArm;
        float offset=rotation(actor,hit,partial);
        arm.xRot+=offset;
        (hit.left?model.leftSleeve:model.rightSleeve).xRot+=offset;
    }
    private ContactRecoil(){}
}
