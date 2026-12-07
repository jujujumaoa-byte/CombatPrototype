package dev.combatprototype.attack;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.AimGeometry;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.ParryDamageHistory;
import dev.combatprototype.defense.BStepManager;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.PerfectDodgeManager;
import dev.combatprototype.defense.TimeStopOwnerFlight;
import dev.combatprototype.playerrage.PlayerRage;
import dev.combatprototype.playerrage.PlayerRageLedger.AttackKind;
import dev.combatprototype.rage.MonsterRage;

import dev.combatprototype.state.ChargeKind;
import java.util.Comparator;
import java.util.function.Predicate;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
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
    private static final int PROTOTYPE_HIT_PHASE = 0;

    private static SlashVolume prototypeVolume(ServerPlayer player, PunchPrototype move, boolean full) {
        Vec3 origin = player.position();
        return new SlashVolume(origin.x, origin.y, origin.z, CombatAim.yaw(player),
                full ? CombatConfig.PUNCH_WIDTH.get() : move.width, CombatConfig.PUNCH_HEIGHT.get(),
                full ? CombatConfig.PUNCH_DEPTH.get() : move.depth);
    }

    static PlayerRage.Attack commitPrototypeRage(ServerPlayer player, PunchPrototype move, PunchPrototype.Charge charge) {
        var kind = charge != null ? AttackKind.CHARGED : move == PunchPrototype.SPRINT ? AttackKind.SPRINT : AttackKind.NORMAL;
        return PlayerRage.commit(player, kind,
                CombatTargets.inVolume(player, prototypeVolume(player, move, charge != null && charge.full())));
    }

    static boolean prototype(OrdinaryActionEvent.Action action, PunchPrototype.Charge charge, boolean blackFlash,
                             boolean ordinaryPressure, PlayerRage.Attack rage) {
        ServerPlayer player = action.player();
        ServerLevel level = player.serverLevel();
        if (!level.getServer().isSameThread()) return false;
        int slot = player.getInventory().selected;
        Vec3 origin = player.position();
        if (!canSettlePrototype(player, level, slot, origin)) return false;

        PunchPrototype move = action.punch();
        Vec3 facing = CombatAim.look(player);
        boolean full = charge != null && charge.full();
        boolean precise = full && blackFlash && CombatConfig.BLACK_FLASH_ENABLED.get();
        var volume = prototypeVolume(player, move, full);
        var targets = CombatTargets.inVolume(player, volume,
                body -> AimGeometry.visiblePoint(player, body.getBoundingBox(), player.getEyePosition(), facing, -1.000001) != null);
        var source = player.damageSources().playerAttack(player);
        var ledger = new OrdinaryDamage.Ledger(action.attackId());
        var stats = PveDamage.snapshot(player);
        float rawDamage = (float) Math.max(0, (charge == null ? move.damage : charge.damage()) + stats.unarmed() - 1);
        float damage = rawDamage * (precise ? CombatConfig.BLACK_FLASH_MULTIPLIER.get().floatValue() : 1f);
        var knockbackSource = precise ? KnockbackSource.BLACK_FLASH : full ? KnockbackSource.CHARGED_FULL : KnockbackSource.NORMAL;
        var counterKind = full ? PerfectCounterattack.Kind.PUNCH : PerfectCounterattack.Kind.UNARMED;
        int hits = 0;
        try (var counter = PerfectCounterattack.begin(player, counterKind, knockbackSource)) {
            for (var target : targets) {
                if (!canSettlePrototype(player, level, slot, origin)) break;
                if (!canReachPrototypeTarget(player, target, volume, facing)) continue;
                boolean allowed = CommonHooks.onPlayerAttackTarget(player, target.struck());
                if (!canSettlePrototype(player, level, slot, origin)) break;
                if (!allowed || !canReachPrototypeTarget(player, target, volume, facing)) {
                    if (!allowed) rage.reject();
                    OrdinaryActionEvent.publish(action, ledger.notAttempted(target, PROTOTYPE_HIT_PHASE));
                    continue;
                }

                LivingEntity core = target.core();
                boolean pressure = ordinaryPressure && OrdinaryActionEvent.permitsPressure(player);
                var receipt = ledger.settleReinforceable(target, PROTOTYPE_HIT_PHASE, source, bonus -> {
                    try (var contact = rage.contact(target, source);
                         var evidence = PerfectDodgeManager.attack(player, action.attackId())) {
                        return target.struck().hurt(source, damage + counter.bonus(core) + (float) bonus);
                    }
                });
                if (receipt.effective()) {
                    hits++;
                    boolean revoltSettled = RevoltAttackResult.settle(player, target.struck(), core, full);
                    boolean canApplyControl = canSettlePrototype(player, level, slot, origin)
                            && canReachPrototypeTarget(player, target, volume, facing);
                    if (canApplyControl && full) {
                        applyStrongKnockback(player, core, source, origin, facing, knockbackSource, true, null, stats.wall());
                    } else if (canApplyControl) {
                        applyPrototypeKnockback(player, core, source, origin, facing, charge == null ? move.knockback : charge.knockback());
                    }
                    if (pressure && !revoltSettled) {
                        int baseStaggerTicks = !full && canApplyControl && canSettlePrototype(player, level, slot, origin)
                                ? move.stagger : 0;
                        OrdinaryActionEvent.applyPressure(action, target, receipt, baseStaggerTicks);
                    }
                    counter.effective(core, source, canApplyControl && canSettlePrototype(player, level, slot, origin));
                    if (canApplyControl) BStepManager.reinforceKnockback(player, core, source, receipt.reinforcementId());
                }
                OrdinaryActionEvent.publish(action, receipt);
            }
        } finally {
            player.resetAttackStrengthTicker();
        }
        if (full) NeoForge.EVENT_BUS.post(new ManualPunchResolvedEvent(player, action.inputToken(), precise, hits, false));
        return hits != 0;
    }

    private static boolean canSettlePrototype(ServerPlayer player, ServerLevel level, int slot, Vec3 origin) {
        return player.level() == level && eligible(player) && player.getInventory().selected == slot
                && player.position().equals(origin) && !player.isSleeping() && !player.isPassenger() && !player.isFallFlying()
                && (!player.getAbilities().flying || TimeStopOwnerFlight.owns(player))
                && player.containerMenu == player.inventoryMenu && AttackWindup.committed(player);
    }

    private static boolean canReachPrototypeTarget(ServerPlayer player, CombatTargets.Target target, SlashVolume volume, Vec3 facing) {
        Entity body = target.struck();
        if (!CombatTargets.legal(player, body, target.core())) return false;
        AABB box = body.getBoundingBox();
        return volume.intersects(new SlashVolume.Bounds(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ))
                && AimGeometry.visiblePoint(player, box, player.getEyePosition(), facing, -1.000001) != null;
    }

    private static void applyPrototypeKnockback(ServerPlayer player, LivingEntity core, DamageSource source,
                                                Vec3 origin, Vec3 facing, double blocks) {
        Vec3 away = core.position().subtract(origin).multiply(1, 0, 1);
        if (away.horizontalDistanceSqr() < 1e-8) away = facing;
        double x = -away.x, z = -away.z;
        Runnable impulse = () -> core.knockback(blocks * 0.45, x, z);
        if (core instanceof ServerPlayer victim) ParryDamageHistory.withExtraKnockback(victim, source, player,
                () -> dev.combatprototype.defense.AxeImpact.knockback(victim, source, impulse));
        else impulse.run();
        core.hurtMarked = true;
    }

    @SubscribeEvent
    public static void released(ChargedAttackReleasedEvent event) {
        if (event.kind() != ChargeKind.PUNCH || event.isHandled()) return;
        event.markHandled();
        manualPunch(event.player(), event.blackFlash(), event.token(), event.source(), event.knockbackSource(), true);
    }

    /** Normal manual charged punch. The grab keeps its separate one-target damage path. */
    public static boolean punch(ServerPlayer player) {
        return manualPunch(player, false, 0, ChargedAttackReleasedEvent.Source.CHARGED, KnockbackSource.CHARGED_FULL, false);
    }

    private static boolean eligible(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && player.getMainHandItem().isEmpty()
                && !StunManager.isStunned(player) && !CombatStatus.blocksActions(player);
    }

    private static boolean manualPunch(ServerPlayer player, boolean blackFlash, long token, ChargedAttackReleasedEvent.Source source,
                                       KnockbackSource knockbackSource, boolean allowOrdinaryPressure) {
        if (!eligible(player)) return false;
        boolean fullCharge = source == ChargedAttackReleasedEvent.Source.CHARGED
                && (knockbackSource == KnockbackSource.CHARGED_FULL || knockbackSource == KnockbackSource.BLACK_FLASH);
        boolean ordinaryPressure = allowOrdinaryPressure && fullCharge && OrdinaryActionEvent.permitsPressure(player);
        player.resetAttackStrengthTicker();
        Vec3 origin = player.position(), facing = CombatAim.look(player);
        var level = player.level();
        var volume = new SlashVolume(origin.x, origin.y, origin.z, CombatAim.yaw(player),
                CombatConfig.PUNCH_WIDTH.get(), CombatConfig.PUNCH_HEIGHT.get(), CombatConfig.PUNCH_DEPTH.get());
        var targets = CombatTargets.inVolume(player, volume);
        var punchSource = player.damageSources().playerAttack(player);
        var rage = PlayerRage.commit(player,
                source == ChargedAttackReleasedEvent.Source.CHARGED ? AttackKind.CHARGED : null, targets);
        var followup = !blackFlash && source != ChargedAttackReleasedEvent.Source.PERFECT_DODGE ? new BlackFlashReward.Attack(player) : null;
        var stats=PveDamage.snapshot(player);
        float damage=stats.punch()*(blackFlash ? CombatConfig.BLACK_FLASH_MULTIPLIER.get().floatValue() : 1f);
        int effective = 0;
        boolean rewarded = false;
        try(var action=PerfectCounterattack.begin(player, PerfectCounterattack.Kind.PUNCH, knockbackSource);
            var evidence=dev.combatprototype.defense.PerfectDodgeManager.attack(player,action.id)) {
        var rating = source == ChargedAttackReleasedEvent.Source.CHARGED ? new OrdinaryActionEvent.Action(player,
                action.id, token, OrdinaryActionEvent.Route.CHARGED_FIST, PunchPrototype.CHARGED,
                knockbackSource == KnockbackSource.NORMAL ? 25 : 60, ordinaryPressure ? 45 : 0) : null;
        boolean ratingHit = false;
        boolean completed = false;
        if (rating != null) NeoForge.EVENT_BUS.post(new OrdinaryActionEvent.Committed(rating));
        try {
        for (var target : targets) {
            if (!eligible(player) || player.level() != level) break;
            if (!CombatTargets.legal(player, target.struck(), target.core())) continue;
            if (!CommonHooks.onPlayerAttackTarget(player, target.struck())) {
                rage.reject();
                continue;
            }
            if (!eligible(player) || !CombatTargets.legal(player, target.struck(), target.core())) continue;
            LivingEntity core = target.core();
            float before = core.getHealth(), absorption = core.getAbsorptionAmount();
            boolean accepted, damaged, credit, revoltSettled;
            long reinforcementId;
            boolean visible = AimGeometry.visiblePoint(player, target.struck().getBoundingBox(),
                    player.getEyePosition(), facing, -1.000001) != null;
            boolean pressure = visible && ordinaryPressure && OrdinaryActionEvent.permitsPressure(player);
            try (var contact = rage.contact(target, punchSource);
                 var observation = CombatHitScope.open(core, punchSource, false);
                 var reinforcement = visible && rating != null ? BStepManager.reserveReinforcement(player, rating.attackId()) : null) {
                float bonus = reinforcement == null ? 0 : reinforcement.damage();
                accepted = followup==null ? target.struck().hurt(punchSource,damage+action.bonus(core)+bonus)
                        : followup.contact(core,m -> target.struck().hurt(punchSource,damage*m+action.bonus(core)+bonus), null);
                boolean protectedHit = observation.wasDefended() || observation.wasLethal() && core.isAlive();
                damaged = core.getHealth() < before || core.getAbsorptionAmount() < absorption;
                credit = accepted && damaged && !protectedHit;
                revoltSettled = credit && visible && observation.effectiveNative(accepted)
                        && RevoltAttackResult.settle(player, target.struck(), core, fullCharge);
                reinforcementId = reinforcement == null ? 0 : reinforcement.settle(credit);
            }
            if (rating != null) {
                if (credit && pressure && !revoltSettled && OrdinaryActionEvent.permitsPressure(player)
                        && CombatTargets.legal(player, target.struck(), core)) {
                    MonsterRage.press(rating, core, MonsterRage.Move.FULL_CHARGED_FIST, 0);
                }
                ratingHit |= credit;
                OrdinaryActionEvent.legacyResult(rating, core.getUUID(), 0, credit, reinforcementId);
            }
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
            BStepManager.reinforceKnockback(player, core, punchSource, reinforcementId);
        }
        completed = eligible(player) && player.level() == level;
        } finally {
            if (rating != null) OrdinaryActionEvent.finished(rating, ratingHit);
        }
        rage.finish(completed);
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
