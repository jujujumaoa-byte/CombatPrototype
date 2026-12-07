package dev.combatprototype.defense;

import dev.combatprototype.attack.KnockbackSource;
import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.aim.CombatFacing;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.PunchHandler;
import dev.combatprototype.attack.SlashVolume;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.input.DerivedActions;
import dev.combatprototype.input.DerivedTap;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import dev.combatprototype.network.CombatNetworking;
import dev.combatprototype.network.PhaseDashInputPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Server-owned phase exit and horizontal path; its action lock never grants damage protection. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class PhaseDashManager {
    private static final double STEP_BLOCKS = 2.0;
    private static final double MIN_MOVE = 1.0E-6;
    private static final Map<UUID, DerivedTap> PENDING = new HashMap<>();
    private static final Map<UUID, Dash> ACTIVE = new HashMap<>();
    private static final Map<UUID, Long> LAST_TOKENS = new HashMap<>();
    private static final ThreadLocal<HitPermit> PERMIT = new ThreadLocal<>();
    public static Predicate<Entity> clientActive = ignored -> false;

    private static final class Dash {
        final ServerPlayer player;
        final ResourceKey<Level> dimension;
        final int slot;
        final Vec3 direction;
        final float yaw;
        final CombatAim.Direction aim;
        double remaining = CombatConfig.PHASE_DASH_RANGE.get();
        final float damage;
        final dev.combatprototype.attack.BlackFlashReward.Attack followup;
        long lastStep;
        boolean resolving;
        Dash(ServerPlayer player) {
            damage=dev.combatprototype.attack.PveDamage.snapshot(player).thrust();
            followup=new dev.combatprototype.attack.BlackFlashReward.Attack(player);
            this.player = player; dimension = player.level().dimension();
            slot = player.getInventory().selected;
            aim = CombatAim.current(player);
            yaw = CombatAim.yaw(player);
            double radians = Math.toRadians(yaw);
            direction = new Vec3(-Math.sin(radians), 0, Math.cos(radians));
        }
        boolean valid() {
            return eligible(player) && dimension.equals(player.level().dimension()) && slot == player.getInventory().selected;
        }
        PhaseDashPath.Step plan() { return PhaseDashPath.plan(player, direction.scale(Math.min(STEP_BLOCKS, remaining))); }
    }

    private static final class HitPermit {
        final Dash dash;
        final CombatTargets.Target target;
        final DamageSource source;
        boolean attack = true;
        HitPermit(Dash dash, CombatTargets.Target target, DamageSource source) {
            this.dash = dash; this.target = target; this.source = source;
        }
    }

    private static Dash current(Entity entity) {
        var dash = ACTIVE.get(entity.getUUID());
        return dash != null && dash.player == entity ? dash : null;
    }
    public static boolean isActorActive(Entity entity) {
        return entity.level().isClientSide ? clientActive.test(entity) : current(entity) != null;
    }
    public static boolean isTravelling(ServerPlayer player) {
        var dash = current(player);
        return dash != null && !dash.resolving;
    }
    private static boolean eligible(ServerPlayer player) {
        return ChargeControl.validPosture(player) && !player.isRemoved() && player.getMainHandItem().isEmpty()
                && player.containerMenu == player.inventoryMenu && !StunManager.isStunned(player)
                && !EntityFreezeManager.isFrozen(player) && !FinisherManager.isActorActive(player)
                && !TimeStopGrabManager.isActorActive(player) && !TimeStopManager.isOwnerActive(player)
                && !DimensionCutManager.isActorActive(player);
    }
    private static UUID phaseSource(ServerPlayer player) {
        var phase = EvasiveEffects.snapshot(player);
        return phase != null && phase.outcome() == ParryOutcome.PHASE ? phase.source() : null;
    }

    public static void handle(ServerPlayer player, PhaseDashInputPayload edge) {
        handle(player, edge, System.nanoTime());
    }

    public static void handle(ServerPlayer player, PhaseDashInputPayload edge, long receivedNanos) {
        if (edge.token() <= 0 || edge.clientTick() < 0 || edge.action() < 0 || edge.action() > PhaseDashInputPayload.CANCEL) return;
        UUID id = player.getUUID();
        DerivedTap first = PENDING.get(id);
        if (edge.action() != PhaseDashInputPayload.PRESS) {
            if (first != null && first.player == player && first.sequence == edge.token()) {
                if (edge.action() == PhaseDashInputPayload.RELEASE && first.matches(player, phaseSource(player))) first.release(player, edge.token());
                else PENDING.remove(id, first);
            }
            return;
        }
        if (edge.token() <= LAST_TOKENS.getOrDefault(id, 0L)) return;
        LAST_TOKENS.put(id, edge.token());
        UUID phase = phaseSource(player);
        if (phase == null || !eligible(player) || current(player) != null || DerivedActions.preparing(player)) {
            clearPending(player);
            return;
        }
        boolean same = first != null && first.matches(player, phase);
        if (same && !first.released()) return;
        PENDING.remove(id);
        if (!same || !first.inWindow(receivedNanos)) {
            PENDING.put(id, new DerivedTap(player, phase, edge.token(), receivedNanos));
            return;
        }

        if (!Float.isFinite(player.getYRot()) || !DerivedActions.reserve(player)) return;
        try {
            start(player, phase, first);
        } finally {
            DerivedActions.release(player);
        }
    }

    private static void start(ServerPlayer player, UUID phase, DerivedTap first) {
        UUID id = player.getUUID();
        Dash dash = new Dash(player);
        Vec3 from = player.position();
        var firstStep = dash.plan();
        if (from.distanceToSqr(firstStep.destination()) <= MIN_MOVE * MIN_MOVE || !dash.valid()
                || !player.position().equals(from) || !first.matches(player, phaseSource(player))
                || ACTIVE.putIfAbsent(id, dash) != null) return;
        try {
            // No phase is consumed for a zero-motion plan. From here until the first displacement,
            // these operations run synchronously, with the ordinary action routes already blocked.
            if (!EvasiveEffects.endPhase(player, phase, true)) { ACTIVE.remove(id, dash); return; }
            CombatFacing.begin(player, dash.aim, 8);
            CombatNetworking.syncActionLocks(player);
            advance(dash, firstStep, ParryManager.clock(player));
        } catch (RuntimeException | Error error) {
            finish(dash);
            throw error;
        }
    }

    private static void advance(Dash dash, PhaseDashPath.Step step, long now) {
        var player = dash.player;
        dash.lastStep = now;
        double moved = player.position().distanceTo(step.destination());
        if (step.hit() && dash.aim == null) player.setYRot(dash.yaw);
        if (moved > MIN_MOVE || step.hit()) {
            player.setSprinting(false);
            EvasiveEffects.moveInternally(player, step.destination(), true);
            dash.remaining = Math.max(0, dash.remaining - moved);
        }
        if (step.hit() || step.stopped() || dash.remaining <= MIN_MOVE) {
            try {
                if (step.hit() && dash.valid() && current(player) == dash) resolve(dash);
            } finally { finish(dash); }
        }
    }

    private static void resolve(Dash dash) {
        dash.resolving = true;
        ServerPlayer player = dash.player;
        Vec3 at = player.position();
        var volume = new SlashVolume(at.x, at.y, at.z, dash.yaw, CombatConfig.PUNCH_WIDTH.get(),
                CombatConfig.PUNCH_HEIGHT.get(), CombatConfig.PUNCH_DEPTH.get());
        var source = player.damageSources().playerAttack(player);
        float damage = dash.damage;
        player.swing(InteractionHand.MAIN_HAND, true);
        player.resetAttackStrengthTicker();
        try (var action = PerfectCounterattack.begin(player, PerfectCounterattack.Kind.PHASE_DASH, KnockbackSource.DERIVED_SKILL);
             var evidence = PerfectDodgeManager.attack(player, action.id)) {
            for (var target : CombatTargets.inVolume(player, volume)) {
                if (!dash.valid() || current(player) != dash) break;
                LivingEntity core = target.core();
                if (!CombatTargets.legal(player, target.struck(), core)) continue;
                var outer = PERMIT.get();
                var permit = new HitPermit(dash, target, source);
                PERMIT.set(permit);
                try {
                    if (!CommonHooks.onPlayerAttackTarget(player, target.struck()) || !dash.valid() || current(player) != dash
                            || !CombatTargets.legal(player, target.struck(), core)) continue;
                    permit.attack = false;
                    float health = core.getHealth(), absorption = core.getAbsorptionAmount();
                    boolean accepted = dash.followup.contact(core,m -> target.struck().hurt(source, damage*m + action.bonus(core)));
                    if (core.getHealth() >= health && core.getAbsorptionAmount() >= absorption) continue;
                    if (accepted && core.isAlive()) PunchHandler.applyPhaseDashKnockback(player, core, source);
                    action.effective(core, source);
                } finally {
                    if (outer == null) PERMIT.remove(); else PERMIT.set(outer);
                }
            }
        }
    }

    public static boolean consumeAttackPermit(Entity player, Entity target) {
        HitPermit permit = PERMIT.get();
        if (permit == null || !permit.attack || permit.dash.player != player || permit.target.struck() != target
                || current(player) != permit.dash) return false;
        permit.attack = false;
        return true;
    }
    public static boolean permitsDamage(DamageSource source, Entity target) {
        HitPermit permit = PERMIT.get();
        return permit != null && !permit.attack && permit.source == source
                && (permit.target.core() == target || permit.target.struck() == target)
                && current(permit.dash.player) == permit.dash;
    }

    static void clearPending(Entity entity) {
        DerivedTap pending = PENDING.get(entity.getUUID());
        if (pending != null && pending.player == entity) PENDING.remove(entity.getUUID(), pending);
    }

    public static void checkPendingEquipment(ServerPlayer player) {
        var pending = PENDING.get(player.getUUID());
        if (pending != null && !pending.equipmentMatches(player)) PENDING.remove(player.getUUID(), pending);
    }
    private static void finish(Dash dash) {
        if (ACTIVE.remove(dash.player.getUUID(), dash)) CombatNetworking.syncActionLocks(dash.player);
    }
    private static void cancel(Entity entity) {
        clearPending(entity);
        var dash = current(entity);
        if (dash != null) finish(dash);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        for (var first : new ArrayList<>(PENDING.values())) {
            if (!eligible(first.player) || !first.matches(first.player, phaseSource(first.player)))
                PENDING.remove(first.player.getUUID(), first);
        }
        for (var dash : new ArrayList<>(ACTIVE.values())) {
            if (!dash.valid() || EvasiveEffects.isPhased(dash.player)) { finish(dash); continue; }
            long now = ParryManager.clock(dash.player);
            if (now <= dash.lastStep || dash.resolving) continue;
            try {
                var step = dash.plan();
                if (dash.valid() && current(dash.player) == dash) advance(dash, step, now); else finish(dash);
            } catch (RuntimeException | Error error) {
                finish(dash);
                throw error;
            }
        }
    }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void death(LivingDeathEvent e) { if (!e.isCanceled()) cancel(e.getEntity()); }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void teleport(EntityTeleportEvent e) {
        if (!e.isCanceled() && !EvasiveEffects.isInternalMovement(e.getEntity())) cancel(e.getEntity());
    }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e) { if (!e.getLevel().isClientSide) cancel(e.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { cancel(e.getEntity()); }
    @SubscribeEvent public static void mode(PlayerEvent.PlayerChangeGameModeEvent e) { cancel(e.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone e) { cancel(e.getOriginal()); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { cancel(e.getEntity()); LAST_TOKENS.remove(e.getEntity().getUUID()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent e) { ACTIVE.clear(); PENDING.clear(); LAST_TOKENS.clear(); PERMIT.remove(); }
    private PhaseDashManager() {}
}
