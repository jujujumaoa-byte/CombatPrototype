package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import net.minecraft.tags.DamageTypeTags;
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
        if (entity.level().isClientSide) return false;
        if (TimeStopManager.emergencyProtection(entity)) return TimeStopManager.protectsEmergency(entity, source);
        return TimeStopManager.protectsOwner(entity)
                || source != null && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                && (DimensionCutManager.protects(entity) || BodyslamManager.protects(entity))
                || EvasiveEffects.immuneTo(entity, source) || ParryManager.ordinaryPhaseProtects(entity, source)
                || !PerfectDodgeManager.evaluating(entity, source)
                && (BStepManager.immuneTo(entity, source) || MicroDodgeManager.immuneTo(entity, source));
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
        if (TimeStopManager.emergencyProtection(event.getEntity()) || TimeStopManager.protectsOwner(event.getEntity())) event.setCanceled(true);
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void explosion(ExplosionKnockbackEvent event) {
        if (TimeStopManager.emergencyProtection(event.getAffectedEntity()) || TimeStopManager.protectsOwner(event.getAffectedEntity()))
            event.setKnockbackVelocity(Vec3.ZERO);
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
