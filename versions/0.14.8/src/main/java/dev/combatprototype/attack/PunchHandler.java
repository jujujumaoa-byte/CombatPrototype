package dev.combatprototype.attack;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.defense.PerfectCounterattack;

import dev.combatprototype.state.ChargeKind;
import java.util.Comparator;
import java.util.function.Predicate;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;

@EventBusSubscriber(modid = CombatMod.ID)
public final class PunchHandler {
    @SubscribeEvent
    public static void released(ChargedAttackReleasedEvent event) {
        if (event.kind() != ChargeKind.PUNCH || event.isHandled()) return;
        event.markHandled();
        manualPunch(event.player(), event.blackFlash(), event.token(), event.source(), event.knockbackSource());
    }

    /** Normal manual charged punch. The grab keeps its separate one-target damage path. */
    public static boolean punch(ServerPlayer player) {
        return manualPunch(player, false, 0, ChargedAttackReleasedEvent.Source.CHARGED, KnockbackSource.CHARGED_FULL);
    }

    private static boolean eligible(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && player.getMainHandItem().isEmpty()
                && !StunManager.isStunned(player) && !CombatStatus.blocksActions(player);
    }

    private static boolean manualPunch(ServerPlayer player, boolean blackFlash, long token, ChargedAttackReleasedEvent.Source source,
                                       KnockbackSource knockbackSource) {
        if (!eligible(player)) return false;
        player.resetAttackStrengthTicker();
        Vec3 origin = player.position(), facing = CombatAim.look(player);
        var level = player.level();
        var volume = new SlashVolume(origin.x, origin.y, origin.z, CombatAim.yaw(player),
                CombatConfig.PUNCH_WIDTH.get(), CombatConfig.PUNCH_HEIGHT.get(), CombatConfig.PUNCH_DEPTH.get());
        var targets = CombatTargets.inVolume(player, volume);
        var punchSource = player.damageSources().playerAttack(player);
        var followup = !blackFlash && source != ChargedAttackReleasedEvent.Source.PERFECT_DODGE ? new BlackFlashReward.Attack(player) : null;
        var stats=PveDamage.snapshot(player);
        float damage=stats.punch()*(blackFlash ? CombatConfig.BLACK_FLASH_MULTIPLIER.get().floatValue() : 1f);
        int effective = 0;
        boolean rewarded = false;
        try(var action=PerfectCounterattack.begin(player, PerfectCounterattack.Kind.PUNCH, knockbackSource);
            var evidence=dev.combatprototype.defense.PerfectDodgeManager.attack(player,action.id)) {
        for (var target : targets) {
            if (!eligible(player) || player.level() != level) break;
            if (!CombatTargets.legal(player, target.struck(), target.core()) || !CommonHooks.onPlayerAttackTarget(player, target.struck())
                    || !eligible(player) || !CombatTargets.legal(player, target.struck(), target.core())) continue;
            LivingEntity core = target.core();
            float before = core.getHealth(), absorption = core.getAbsorptionAmount();
            boolean accepted = followup==null ? target.struck().hurt(punchSource,damage+action.bonus(core))
                    : followup.contact(core,m -> target.struck().hurt(punchSource,damage*m+action.bonus(core)));
            boolean damaged = core.getHealth() < before || core.getAbsorptionAmount() < absorption;
            CombatDiagnostics.log("manual punch token={} blackFlash={} target={} core={} accepted={} before={} after={} effective={}",
                    token, blackFlash, target.struck().getType(), core.getUUID(), accepted, before, core.getHealth(), damaged);
            if (!damaged) continue;
            effective++;
            if (blackFlash && !rewarded && player.isAlive() && player.getHealth() > 0) {
                rewarded = true; // reserve before health/config/third-party callbacks can re-enter
                BlackFlashReward.grant(player);
            }
            if (accepted && core.isAlive()) applyStrongKnockback(player, core, punchSource, origin, facing, knockbackSource, true, null,stats.wall());
            action.effective(core,punchSource);
        }
        }
        NeoForge.EVENT_BUS.post(new ManualPunchResolvedEvent(player, token, blackFlash, effective, rewarded));
        player.displayClientMessage(Component.translatable(effective > 0 ? "combatprototype.punch.hit" : targets.isEmpty() ? "combatprototype.punch.miss" : "combatprototype.punch.blocked"), true);
        return effective > 0;
    }

    /** Shared real-body ray for ordinary-reach punch and the bounded three-block grab. */
    public static Entity targetOnRay(ServerPlayer player, double reach, Predicate<Entity> eligible) {
        if (!Double.isFinite(reach) || reach <= 0) return null;
        Vec3 eye = player.getEyePosition();
        Vec3 path = CombatAim.look(player).scale(reach);
        Vec3 end = eye.add(path);
        var obstruction = player.level().clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double blockDistance = obstruction.getType() == HitResult.Type.MISS ? reach * reach : eye.distanceToSqr(obstruction.getLocation());
        AABB search = player.getBoundingBox().expandTowards(path).inflate(1.0);
        Entity target = player.level().getEntities(player, search,
                        entity -> entity.isAlive() && entity.isPickable() && !entity.isSpectator() && !entity.isPassengerOfSameVehicle(player) && eligible.test(entity))
                .stream().filter(entity -> rayDistance(entity, eye, end) < blockDistance - 1.0E-7)
                .min(Comparator.comparingDouble(entity -> rayDistance(entity, eye, end))).orElse(null);
        CombatDiagnostics.log("punch ray player={} eye={} end={} blockDistance={} target={} id={}", player.getUUID(), eye, end, blockDistance,
                target == null ? null : target.getType(), target == null ? -1 : target.getId());
        return target;
    }

    /** An external impulse without an attack source retains the victim's resistance. */
    public static void applyStrongKnockback(ServerPlayer player, LivingEntity living, DamageSource punchSource) {
        applyStrongKnockback(player, living, punchSource, player.position(), player.getLookAngle(), KnockbackSource.NORMAL, true, null,PveDamage.snapshot(player).wall());
    }
    public static void applyGrabFinalKnockback(ServerPlayer player, LivingEntity living, DamageSource source, SpareDamage.Origin spare,float wallDamage) {
        applyStrongKnockback(player, living, source, player.position(), player.getLookAngle(), KnockbackSource.DERIVED_SKILL, true, spare,wallDamage);
    }
    public static void applyPhaseDashKnockback(ServerPlayer player, LivingEntity living, DamageSource source) {
        applyStrongKnockback(player, living, source, player.position(), player.getLookAngle(), KnockbackSource.DERIVED_SKILL, false, null,0);
    }
    private static void applyStrongKnockback(ServerPlayer player, LivingEntity living, DamageSource punchSource,
                                             Vec3 origin, Vec3 facing, KnockbackSource source, boolean wallBonus, SpareDamage.Origin spare,float wallDamage) {
        if (living.isAlive()) {
            Vec3 direction = living.position().subtract(origin).multiply(1, 0, 1);
            if (direction.horizontalDistanceSqr() < 1.0E-8) direction = facing.multiply(1, 0, 1);
            if (direction.horizontalDistanceSqr() < 1.0E-8) direction = new Vec3(0, 0, 1);
            Vec3 impulseDirection = direction;
            Runnable impulse = () -> living.knockback(CombatConfig.PUNCH_KNOCKBACK.get(), -impulseDirection.x, -impulseDirection.z);
            boolean moved = FistKnockback.apply(living, source, () -> {
                if (living instanceof ServerPlayer victim) ParryDamageHistory.withExtraKnockback(victim, punchSource, player,
                        () -> dev.combatprototype.defense.AxeImpact.knockback(victim, punchSource, impulse));
                else impulse.run();
            });
            if (moved) {
                living.hurtMarked = true;
                if (!wallBonus) return;
                KnockbackWallCollision.track(player, living, spare,wallDamage);
                if (living instanceof ServerPlayer victim)
                    ParryDamageHistory.attachCompensationCleanup(victim, punchSource, player, KnockbackWallCollision.cancellationFor(living));
            }
        }
    }

    private static double rayDistance(Entity entity, Vec3 from, Vec3 to) {
        AABB box = entity.getBoundingBox().inflate(entity.getPickRadius());
        if (box.contains(from)) return 0.0;
        return box.clip(from, to).map(from::distanceToSqr).orElse(Double.POSITIVE_INFINITY);
    }
    private PunchHandler() {}
}
