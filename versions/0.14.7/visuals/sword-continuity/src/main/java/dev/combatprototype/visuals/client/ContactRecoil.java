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
    private record Touch(int began,boolean left) {}
    private static final WeakHashMap<LivingEntity,Touch> touches=new WeakHashMap<>();
    static void hit(LivingEntity actor,Vec3 at) {
        Vec3 side=Vec3.directionFromRotation(0,actor.yBodyRot+90);
        touches.put(actor,new Touch(actor.tickCount,at.subtract(actor.position()).dot(side)>0));
    }
    private static float rotation(LivingEntity actor,Touch hit,float partial){
        float age=actor.tickCount-hit.began+partial;
        return age<0 || age>=4 ? 0 : .22f*(1-Mth.clamp((age-1)/3,0,1));
    }
    public static void golem(IronGolemModel<?> model,IronGolem actor,float partial){
        var hit=touches.get(actor);if(hit==null)return;
        model.root().getChild(hit.left?"left_arm":"right_arm").xRot+=rotation(actor,hit,partial);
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
