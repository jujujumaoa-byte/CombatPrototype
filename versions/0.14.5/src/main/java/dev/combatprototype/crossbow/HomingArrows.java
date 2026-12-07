package dev.combatprototype.crossbow;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.mixin.ArrowPiercingAccess;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Vanilla arrow entity, network tracking and collision, with bounded server-only guidance saved in NeoForge data. */
@EventBusSubscriber(modid=CombatMod.ID)
public final class HomingArrows {
    private static final String KEY="CombatPrototypeHoming";
    public static void attach(AbstractArrow arrow,ServerPlayer owner,CombatTargets.Target target,double damage) {
        CompoundTag data=new CompoundTag();
        data.putUUID("Owner",owner.getUUID());data.putUUID("Target",target.core().getUUID());
        data.putUUID("Struck",target.struck().getUUID());data.putInt("StruckId",target.struck().getId());
        data.putBoolean("Guided",true);data.putBoolean("Assigned",true);data.putInt("Age",0);
        data.putInt("Lifetime",CombatConfig.CROSSBOW_ARROW_LIFETIME.get());
        data.putDouble("Speed",CombatConfig.CROSSBOW_ARROW_SPEED.get());
        data.putDouble("Turn",CombatConfig.CROSSBOW_ARROW_TURN.get());
        // Locking measures the target's box center from the player's eyes; arrows originate slightly
        // below those eyes. Use the same target point and include that initial origin offset so a
        // legal edge-of-range lock is never born outside its own guidance range.
        double range=Math.max(CombatConfig.CROSSBOW_TRACK_RANGE.get(),CombatConfig.CROSSBOW_SEARCH_RANGE.get());
        range=Math.max(range,arrow.position().distanceTo(CrossbowLock.aimPoint(target.struck()))+1.0E-6);
        data.putDouble("Range",range);data.putDouble("Damage",damage);
        arrow.getPersistentData().put(KEY,data);
        arrow.setBaseDamage(HomingSteering.damageCoefficient(damage,(float)arrow.getDeltaMovement().length()));
    }
    public static boolean isSpecial(AbstractArrow arrow){return arrow.getPersistentData().contains(KEY,10);}
    public static boolean isGuided(AbstractArrow arrow){return isSpecial(arrow)&&arrow.getPersistentData().getCompound(KEY).getBoolean("Guided");}
    public static UUID targetId(AbstractArrow arrow){var d=arrow.getPersistentData().getCompound(KEY);return d.hasUUID("Target")?d.getUUID("Target"):null;}

    private static void stop(AbstractArrow arrow,CompoundTag data) {data.putBoolean("Guided",false);}
    private static boolean reflected(AbstractArrow arrow,CompoundTag data) {
        if(arrow.getOwner()!=null&&data.hasUUID("Owner")&&!arrow.getOwner().getUUID().equals(data.getUUID("Owner"))) {
            stop(arrow,data);data.putBoolean("Assigned",false);return true;
        }
        return !data.getBoolean("Assigned");
    }
    private static ServerPlayer owner(AbstractArrow arrow,CompoundTag data) {
        return arrow.getOwner() instanceof ServerPlayer player&&player.isAlive()&&!player.isRemoved()&&!player.hasDisconnected()
                &&player.level()==arrow.level()&&data.hasUUID("Owner")&&player.getUUID().equals(data.getUUID("Owner"))?player:null;
    }
    private static Entity target(ServerLevel level,CompoundTag data) {
        if(!data.hasUUID("Target")||!data.hasUUID("Struck"))return null;
        Entity core=level.getEntity(data.getUUID("Target"));
        if(core==null||!core.isAlive()||core.isRemoved())return null;
        if(core.getUUID().equals(data.getUUID("Struck")))return core;
        Entity part=level.getEntity(data.getInt("StruckId"));
        var resolved=part==null?null:ForcedHealthDamage.resolve(part);
        return resolved!=null&&resolved.core()==core&&part.getUUID().equals(data.getUUID("Struck"))?part:null;
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void tick(EntityTickEvent.Pre event) {
        if(!(event.getEntity() instanceof AbstractArrow arrow)||!(arrow.level() instanceof ServerLevel level)||!isSpecial(arrow)
                ||EntityFreezeManager.isFrozen(arrow))return;
        CompoundTag d=arrow.getPersistentData().getCompound(KEY);
        int age=d.getInt("Age"),lifetime=d.getInt("Lifetime");
        if(lifetime<1||lifetime>12000||age<0||age>=lifetime){arrow.discard();return;}
        d.putInt("Age",age+1);
        if(reflected(arrow,d))return;
        if(!d.getBoolean("Guided"))return;
        ServerPlayer player=owner(arrow,d);Entity target=target(level,d);
        var resolved=target==null?null:ForcedHealthDamage.resolve(target);
        double range=d.getDouble("Range");
        if(player==null||resolved==null||!CombatTargets.legal(player,target,resolved.core())||!Double.isFinite(range)||range<=0
                ||arrow.position().distanceToSqr(CrossbowLock.aimPoint(target))>range*range||!level.hasChunkAt(arrow.blockPosition())){stop(arrow,d);return;}
        var direction=CrossbowLock.aimPoint(target).subtract(arrow.position());var velocity=arrow.getDeltaMovement();
        var next=HomingSteering.turn(velocity.x,velocity.y,velocity.z,direction.x,direction.y,direction.z,d.getDouble("Speed"),d.getDouble("Turn"));
        if(next==null){stop(arrow,d);return;}
        arrow.setDeltaMovement(next.x(),next.y(),next.z());arrow.hasImpulse=true;
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void impact(ProjectileImpactEvent event) {
        if(!(event.getProjectile() instanceof AbstractArrow arrow)||arrow.level().isClientSide||!isSpecial(arrow))return;
        CompoundTag d=arrow.getPersistentData().getCompound(KEY);
        if(reflected(arrow,d))return; // A real parry/deflection transfers it back to normal vanilla handling.
        if(event.getRayTraceResult() instanceof EntityHitResult hit) {
            var player=owner(arrow,d);var resolved=ForcedHealthDamage.resolve(hit.getEntity());
            // A crossing body physically intercepts the arrow, but cannot turn another target's assigned
            // projectile into a second hit or friendly fire. It is consumed rather than passing through.
            if(player==null||resolved==null||!d.hasUUID("Target")||!resolved.core().getUUID().equals(d.getUUID("Target"))
                    ||!CombatTargets.legal(player,hit.getEntity(),resolved.core())) {event.setCanceled(true);arrow.discard();return;}
            arrow.setCritArrow(false);((ArrowPiercingAccess)arrow).combatprototype$setPiercing((byte)0);
            arrow.setBaseDamage(HomingSteering.damageCoefficient(d.getDouble("Damage"),(float)arrow.getDeltaMovement().length()));
        }
        stop(arrow,d); // Vanilla processes this actual entity/block collision. Never cancel walls.
    }
    private HomingArrows(){}
}
