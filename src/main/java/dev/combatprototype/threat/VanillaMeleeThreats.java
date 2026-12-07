package dev.combatprototype.threat;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.mixin.IronGolemThreatAccess;
import dev.combatprototype.mixin.MobThreatReachAccess;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static dev.combatprototype.threat.ThreatEvent.*;
import static dev.combatprototype.threat.VanillaThreats.*;

/** The golem prototype delays only the vanilla melee goal's committed strike against a player. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class VanillaMeleeThreats {
    public static final String DISABLE_GOLEM = "combatprototype.threat.disableGolem";
    public static final String DISABLE_MELEE = "combatprototype.threat.disableMelee";
    public static final int GOLEM_WINDUP_TICKS = 8;
    private static final Map<IronGolem, Plan> PLANS = new HashMap<>();
    private static final ThreadLocal<Strike> STRIKE = new ThreadLocal<>();

    private record Plan(MeleeAttackGoal goal, IronGolem golem, ServerPlayer player, long committed, long decision,
                        Key key, Vec3 origin) {}
    private static final class Strike {
        final Plan plan;
        Observation observation;

        Strike(Plan plan) { this.plan = plan; }
    }

    public static boolean startWindup(MeleeAttackGoal goal, Mob mob, Entity target) {
        if (Boolean.getBoolean(DISABLE_GOLEM) || mob.getClass() != IronGolem.class
                || !(mob.level() instanceof ServerLevel level) || !(target instanceof ServerPlayer player)) return false;
        IronGolem golem = (IronGolem) mob;
        if (!canContinue(golem, player) || !golem.isWithinMeleeAttackRange(player) || !golem.hasLineOfSight(player)) return false;
        if (PLANS.containsKey(golem)) return true;
        long now = tick(level);
        long decision = now + GOLEM_WINDUP_TICKS;
        var ledger = ledger(level);
        Key key = ledger.candidate(source(GOLEM, golem, level), player.getUUID(), now);
        if (key == null || !ledger.commit(key, now, decision, reach(golem), Relationship.HOSTILE)) return false;
        PLANS.put(golem, new Plan(goal, golem, player, now, decision, key, golem.position()));
        golem.getNavigation().stop();
        ((IronGolemThreatAccess) golem).combatprototype$setAttackAnimationTick(10);
        level.broadcastEntityEvent(golem, (byte) 4);
        return true;
    }

    public static boolean hasWindup(IronGolem golem) {
        return PLANS.containsKey(golem);
    }

    public static void tickGoal(MeleeAttackGoal goal, Mob mob) {
        if (!(mob instanceof IronGolem golem) || !(mob.level() instanceof ServerLevel level)) return;
        Plan plan = PLANS.get(golem);
        if (plan == null || plan.goal != goal) return;
        long now = tick(level);
        if (Boolean.getBoolean(DISABLE_GOLEM) || !ledger(level).isAdapterEnabled(GOLEM)
                || now > plan.decision || !canContinue(golem, plan.player)) {
            cancel(plan, level, now);
            return;
        }
        if (now < plan.decision) return;
        PLANS.remove(golem);
        resolve(plan, level, now);
    }

    public static void stopGoal(MeleeAttackGoal goal, Mob mob) {
        if (!(mob instanceof IronGolem golem) || !(mob.level() instanceof ServerLevel level)) return;
        Plan plan = PLANS.get(golem);
        if (plan != null && plan.goal == goal) cancel(plan, level, tick(level));
    }

    public static boolean holdingPosition(MeleeAttackGoal goal, Mob mob) {
        Plan plan = PLANS.get(mob);
        return plan != null && plan.goal == goal && !Boolean.getBoolean(DISABLE_GOLEM)
                && ledger((ServerLevel) mob.level()).isAdapterEnabled(GOLEM);
    }

    private static void resolve(Plan plan, ServerLevel level, long now) {
        IronGolem golem = plan.golem;
        ServerPlayer player = plan.player;
        Reach reach = reach(golem);
        Observation outcome;
        if (!golem.hasLineOfSight(player)) {
            outcome = outcome(player, Obstruction.BLOCK, Outcome.BLOCKED, Evidence.AUTHORITATIVE);
        } else if (golem.isWithinMeleeAttackRange(player)) {
            Strike previous = STRIKE.get();
            Strike strike = new Strike(plan);
            STRIKE.set(strike);
            try {
                golem.doHurtTarget(player);
            } finally {
                if (previous == null) STRIKE.remove();
                else STRIKE.set(previous);
            }
            outcome = strike.observation != null ? strike.observation
                    : outcome(player, Obstruction.UNKNOWN, Outcome.PROTECTED, Evidence.UNCONFIRMED);
        } else {
            Movement movement = golem.position().distanceToSqr(plan.origin) <= .25 * .25
                    ? exit(player, reach, plan.committed + 1) : null;
            DamageSource damage = golem.damageSources().mobAttack(golem);
            if (movement == null) outcome = outcome(player, Obstruction.CLEAR, Outcome.MISS, Evidence.AUTHORITATIVE);
            else if (blockedBefore(level, golem, player, movement)) {
                outcome = outcome(player, Obstruction.BLOCK, Outcome.BLOCKED, Evidence.AUTHORITATIVE);
            } else if (canProveCounterfactual(player, damage)) outcome = avoided(player, movement);
            else outcome = outcome(player, Obstruction.UNKNOWN, Outcome.PROTECTED, Evidence.UNCONFIRMED);
        }
        ledger(level).resolve(plan.key, now, reach, outcome);
    }

    private static boolean blockedBefore(ServerLevel level, IronGolem golem, ServerPlayer player, Movement movement) {
        Vec3 beforeEye = player.getEyePosition().add(movement.before().getCenter().subtract(movement.after().getCenter()));
        return level.clip(new ClipContext(golem.getEyePosition(), beforeEye, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, golem)).getType() != HitResult.Type.MISS;
    }

    private static boolean canContinue(IronGolem golem, ServerPlayer player) {
        return golem.isAlive() && !golem.isRemoved() && !golem.isNoAi() && !golem.isPlayerCreated()
                && golem.getTarget() == player && !player.isPassenger() && vulnerableTarget(player) && !friendly(golem, player)
                && golem.getAttributeValue(Attributes.ATTACK_DAMAGE) > 0
                && !EntityFreezeManager.isFrozen(golem) && StunManager.remainingTicks(golem) == 0;
    }

    /** The existing animation starts at commitment. Only the same delayed strike skips replaying it. */
    public static boolean delayedStrike(IronGolem golem) {
        Strike strike = STRIKE.get();
        return strike != null && strike.plan.golem == golem;
    }

    public static boolean golemHurt(IronGolem golem, Entity target, DamageSource source, BooleanSupplier original) {
        Strike strike = STRIKE.get();
        if (strike == null || strike.plan.golem != golem || strike.plan.player != target
                || source.getDirectEntity() != golem || source.getEntity() != golem) return original.getAsBoolean();
        DamageResult result = nativeHurt(strike.plan.player, source, strike.plan.key, original);
        strike.observation = result.observation();
        return result.accepted();
    }

    /** Same-tick evidence for a supported native Mob.doHurtTarget. No inferred early commitment. */
    public static boolean directMelee(Mob mob, Entity target, DamageSource damage, float amount,
                                      AABB attackBox, BooleanSupplier original) {
        if (Boolean.getBoolean(DISABLE_MELEE) || mob.getClass() != Zombie.class || !(target instanceof ServerPlayer player)
                || !(mob.level() instanceof ServerLevel level) || mob.getTarget() != player || player.isPassenger()
                || friendly(mob, player) || !vulnerableTarget(player) || !mob.isAlive() || mob.isRemoved()
                || !Float.isFinite(amount) || amount <= 0 || damage.getEntity() != mob || damage.getDirectEntity() != mob
                || !mob.isWithinMeleeAttackRange(player) || !mob.hasLineOfSight(player)) return original.getAsBoolean();
        long now = tick(level);
        Reach reach = new Reach(attackBox);
        var ledger = ledger(level);
        Key key = ledger.candidate(source(MELEE, mob, level), player.getUUID(), now);
        if (key == null || !ledger.commit(key, now, now, reach, Relationship.HOSTILE)) return original.getAsBoolean();
        DamageResult result = nativeHurt(player, damage, key, original);
        ledger.resolve(key, now, reach, result.observation());
        return result.accepted();
    }

    private static Reach reach(Mob mob) {
        return new Reach(((MobThreatReachAccess) mob).combatprototype$attackReach());
    }

    private static Source source(String provider, LivingEntity attacker, ServerLevel level) {
        return new Source(provider, attacker.getUUID(), attacker.getUUID(), level.dimension());
    }

    private static void cancel(Plan plan, ServerLevel level, long now) {
        PLANS.remove(plan.golem);
        ledger(level).expire(plan.key, now);
    }

    @SubscribeEvent
    public static void leave(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof IronGolem golem)) return;
        Plan plan = PLANS.get(golem);
        if (plan != null) cancel(plan, level, tick(level));
    }

    @SubscribeEvent
    public static void clearMissedDeadlines(ServerTickEvent.Post event) {
        long now = tick(event.getServer().overworld());
        for (Plan plan : java.util.List.copyOf(PLANS.values())) {
            if (plan.golem.level() instanceof ServerLevel level && level.getServer() == event.getServer()
                    && (now >= plan.decision || Boolean.getBoolean(DISABLE_GOLEM)
                    || !ledger(level).isAdapterEnabled(GOLEM))) cancel(plan, level, now);
        }
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent event) {
        PLANS.keySet().removeIf(golem -> golem.getServer() == event.getServer());
        STRIKE.remove();
    }

    private VanillaMeleeThreats() {}
}
