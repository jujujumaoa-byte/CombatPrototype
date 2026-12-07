package dev.combatprototype.attack;

import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.defense.ParryManager;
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
        manualPunch(event.player(), event.blackFlash(), event.token());
    }

    /** Normal manual charged punch. The grab keeps its separate one-target damage path. */
    public static boolean punch(ServerPlayer player) {
        return manualPunch(player, false, 0);
    }

    private static boolean eligible(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && player.getMainHandItem().isEmpty()
                && !StunManager.isStunned(player) && !CombatStatus.blocksActions(player);
    }

    private static boolean manualPunch(ServerPlayer player, boolean blackFlash, long token) {
        if (!eligible(player)) return false;
        player.resetAttackStrengthTicker();
        Vec3 origin = player.position(), facing = player.getLookAngle();
        var level = player.level();
        var volume = new SlashVolume(origin.x, origin.y, origin.z, player.getYRot(),
                CombatConfig.PUNCH_WIDTH.get(), CombatConfig.PUNCH_HEIGHT.get(), CombatConfig.PUNCH_DEPTH.get());
        var targets = CombatTargets.inVolume(player, volume);
        var punchSource = player.damageSources().playerAttack(player);
        float damage = (float) (CombatConfig.PUNCH_DAMAGE.get() * (blackFlash ? CombatConfig.BLACK_FLASH_MULTIPLIER.get() : 1.0));
        int effective = 0;
        boolean rewarded = false;
        try(var action=dev.combatprototype.defense.PerfectCounterattack.begin(player,dev.combatprototype.defense.PerfectCounterattack.Kind.PUNCH);
            var evidence=dev.combatprototype.defense.PerfectDodgeManager.attack(player,action.id)) {
        for (var target : targets) {
            if (!eligible(player) || player.level() != level) break;
            if (!CombatTargets.legal(player, target.struck(), target.core()) || !CommonHooks.onPlayerAttackTarget(player, target.struck())
                    || !eligible(player) || !CombatTargets.legal(player, target.struck(), target.core())) continue;
            LivingEntity core = target.core();
            float before = core.getHealth(), absorption = core.getAbsorptionAmount();
            boolean accepted = target.struck().hurt(punchSource, damage+action.bonus(core));
            boolean damaged = core.getHealth() < before || core.getAbsorptionAmount() < absorption;
            CombatDiagnostics.log("manual punch token={} blackFlash={} target={} core={} accepted={} before={} after={} effective={}",
                    token, blackFlash, target.struck().getType(), core.getUUID(), accepted, before, core.getHealth(), damaged);
            if (!damaged) continue;
            effective++;
            if (blackFlash && !rewarded && player.isAlive() && player.getHealth() > 0) {
                rewarded = true; // reserve before health/config/third-party callbacks can re-enter
                player.setHealth((float) Math.min(player.getMaxHealth(), player.getHealth() + CombatConfig.BLACK_FLASH_HEAL.get()));
                ParryManager.clearCooldown(player);
                dev.combatprototype.feedback.CombatSubtitles.blackFlash(player);
            }
            if (accepted && core.isAlive()) applyStrongKnockback(player, core, punchSource, origin, facing, true);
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
        Vec3 end = eye.add(player.getLookAngle().scale(reach));
        var obstruction = player.level().clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double blockDistance = obstruction.getType() == HitResult.Type.MISS ? reach * reach : eye.distanceToSqr(obstruction.getLocation());
        AABB search = player.getBoundingBox().expandTowards(player.getLookAngle().scale(reach)).inflate(1.0);
        Entity target = player.level().getEntities(player, search,
                        entity -> entity.isAlive() && entity.isPickable() && !entity.isSpectator() && !entity.isPassengerOfSameVehicle(player) && eligible.test(entity))
                .stream().filter(entity -> rayDistance(entity, eye, end) < blockDistance - 1.0E-7)
                .min(Comparator.comparingDouble(entity -> rayDistance(entity, eye, end))).orElse(null);
        CombatDiagnostics.log("punch ray player={} eye={} end={} blockDistance={} target={} id={}", player.getUUID(), eye, end, blockDistance,
                target == null ? null : target.getType(), target == null ? -1 : target.getId());
        return target;
    }

    /** Keeps the original resistance/events, precise velocity journal and wall-source ownership. */
    public static void applyStrongKnockback(ServerPlayer player, LivingEntity living, DamageSource punchSource) {
        applyStrongKnockback(player, living, punchSource, player.position(), player.getLookAngle(), true);
    }
    public static void applyPhaseDashKnockback(ServerPlayer player, LivingEntity living, DamageSource source) {
        applyStrongKnockback(player, living, source, player.position(), player.getLookAngle(), false);
    }
    private static void applyStrongKnockback(ServerPlayer player, LivingEntity living, DamageSource punchSource,
                                             Vec3 origin, Vec3 facing, boolean wallBonus) {
        if (living.isAlive()) {
            // Official knockback preserves resistance and the cancellable/modifiable NeoForge event.
            Vec3 before = living.getDeltaMovement();
            Vec3 direction = living.position().subtract(origin).multiply(1, 0, 1);
            if (direction.horizontalDistanceSqr() < 1.0E-8) direction = facing.multiply(1, 0, 1);
            if (direction.horizontalDistanceSqr() < 1.0E-8) direction = new Vec3(0, 0, 1);
            Vec3 impulseDirection = direction;
            if (living instanceof ServerPlayer victim)
                ParryDamageHistory.withExtraKnockback(victim, punchSource, player,
                        () -> living.knockback(CombatConfig.PUNCH_KNOCKBACK.get(), -impulseDirection.x, -impulseDirection.z));
            else living.knockback(CombatConfig.PUNCH_KNOCKBACK.get(), -direction.x, -direction.z);
            if (living.getDeltaMovement().distanceToSqr(before) > 1.0E-10) {
                living.hurtMarked = true;
                if (!wallBonus) return;
                KnockbackWallCollision.track(player, living);
                if (living instanceof ServerPlayer victim)
                    ParryDamageHistory.attachCompensationCleanup(victim, punchSource, player, KnockbackWallCollision.cancellationFor(living));
            } else if (wallBonus) {
                KnockbackWallCollision.clear(living);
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
