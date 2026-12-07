package dev.combatprototype.defense;
import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.network.TrialPose;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
@EventBusSubscriber(modid=CombatMod.ID)
public final class ZombieTrial {
    private record Swing(ServerPlayer target,long start,Vec3 direction){}
    private static final java.util.Map<Zombie,Swing> swings=new java.util.WeakHashMap<>();
    public static boolean begin(net.minecraft.world.entity.PathfinderMob mob,net.minecraft.world.entity.LivingEntity target){
        if(!CombatConfig.ZOMBIE_WINDUP.get() || !(mob instanceof Zombie zombie) || zombie.getType()!=EntityType.ZOMBIE || zombie.getClass()!=Zombie.class ||
            zombie.isBaby() || !zombie.getMainHandItem().isEmpty() || !zombie.getOffhandItem().isEmpty() || !(target instanceof ServerPlayer player)) return false;
        if(net.neoforged.fml.ModList.get().isLoaded("epicfight")) return false;
        swings.put(zombie,new Swing(player,zombie.level().getGameTime(),direction(zombie,player)));
        TrialPose.send(zombie,1);return true;
    }
    private static Vec3 direction(Zombie zombie,ServerPlayer target){return target.position().subtract(zombie.position()).multiply(1,0,1).normalize();}
    public static void interrupt(net.minecraft.world.entity.Entity target){if(target instanceof Zombie zombie && swings.remove(zombie)!=null) TrialPose.send(zombie,0);}
    @SubscribeEvent public static void tick(EntityTickEvent.Pre event){
        if(!(event.getEntity() instanceof Zombie zombie) || zombie.level().isClientSide)return;
        var swing=swings.get(zombie);if(swing==null)return;var target=swing.target;
        if(!CombatConfig.ZOMBIE_WINDUP.get() || !zombie.isAlive() || !target.isAlive() || target.level()!=zombie.level() || target!=zombie.getTarget() || !zombie.getMainHandItem().isEmpty() || dev.combatprototype.control.StunManager.isStunned(zombie) || dev.combatprototype.control.EntityFreezeManager.isFrozen(zombie)){interrupt(zombie);return;}
        long age=zombie.level().getGameTime()-swing.start;
        if(age<=5){swings.put(zombie,new Swing(target,swing.start,direction(zombie,target)));return;}
        if(age<8)return;
        swings.remove(zombie);
        Vec3 hand=zombie.position().add(0,zombie.getBbHeight()*.65,0),end=hand.add(swing.direction.scale(1.85));
        zombie.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        var box=target.getBoundingBox().inflate(.28,.18,.28);
        Vec3 contact=box.contains(hand)?hand:box.clip(hand,end).orElse(null);
        if(contact!=null && zombie.level().clip(new net.minecraft.world.level.ClipContext(hand,contact,net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE,zombie)).getType()==net.minecraft.world.phys.HitResult.Type.MISS && zombie.canAttack(target)) zombie.doHurtTarget(target);
    }
    @SubscribeEvent public static void facePunch(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Zombie zombie) || zombie.level().isClientSide) return;
        var swing = swings.get(zombie);
        if (swing == null || swing.direction.horizontalDistanceSqr() < 1.0e-8) return;
        // Apply after the vanilla look controls so the visible windup uses the same locked line as the impact.
        float yaw = (float) Math.toDegrees(Math.atan2(-swing.direction.x, swing.direction.z));
        zombie.setYRot(yaw);
        zombie.setYBodyRot(yaw);
        zombie.setYHeadRot(yaw);
    }
    @SubscribeEvent public static void leave(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event){if(event.getEntity() instanceof Zombie zombie) swings.remove(zombie);}
    private ZombieTrial(){}
}
