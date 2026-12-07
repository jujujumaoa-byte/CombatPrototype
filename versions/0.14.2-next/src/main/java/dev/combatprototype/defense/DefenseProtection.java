package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityInvulnerabilityCheckEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.level.ExplosionKnockbackEvent;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.damagesource.DamageContainer;

/** Skill-owned immunity, independent from the entity's existing vanilla/mod invulnerability flags. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class DefenseProtection {
    public static boolean immuneTo(Entity entity, DamageSource source) {
        return !entity.level().isClientSide && (TimeStopManager.isOwnerActive(entity)
                || EvasiveEffects.immuneTo(entity, source) || !PerfectDodgeManager.evaluating(entity,source)&&MicroDodgeManager.immuneTo(entity, source));
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void invulnerability(EntityInvulnerabilityCheckEvent event) {
        if (immuneTo(event.getEntity(), event.getSource())) event.setInvulnerable(true);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void incoming(LivingIncomingDamageEvent event) {
        if (immuneTo(event.getEntity(), event.getSource())) event.setCanceled(true);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void knockback(LivingKnockBackEvent event) {
        if (TimeStopManager.isOwnerActive(event.getEntity())) event.setCanceled(true);
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void explosion(ExplosionKnockbackEvent event) {
        if (TimeStopManager.isOwnerActive(event.getAffectedEntity())) event.setKnockbackVelocity(Vec3.ZERO);
    }
    @SubscribeEvent public static void damage(LivingDamageEvent.Post event) {
        if (event.getSource().getEntity() instanceof ServerPlayer attacker
                && (event.getNewDamage() > 0 || event.getReduction(DamageContainer.Reduction.ABSORPTION) > 0))
        {
            dev.combatprototype.attack.CombatHitScope.onDamagePost(event.getEntity(), event.getSource());
            if (CombatHitIdentity.canCounter(event.getEntity(), event.getSource()))
                TimeStopManager.effectiveAttack(attacker, event.getEntity());
        }
    }
    private DefenseProtection() {}
}
