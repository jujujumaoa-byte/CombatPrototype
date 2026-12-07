package dev.combatprototype.threat;

import dev.combatprototype.crossbow.HomingArrows;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.mixin.ProjectileCollisionAccess;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.SpectralArrow;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import static dev.combatprototype.threat.ThreatEvent.*;
import static dev.combatprototype.threat.VanillaThreats.*;

/** One non-piercing native flight, with at most one sweep that can prove avoidance. */
public final class VanillaArrowThreats {
    public static final String DISABLE_ARROW = "combatprototype.threat.disableArrow";
    private static final double NATIVE_MARGIN = (double) .3F;
    private static final double TIE = 1.0E-8;

    public static final class Flight {
        final ThreatLedger.SweepSeries sweeps;
        final LivingEntity owner;
        final long committedTick;
        Segment segment;
        boolean terminal;

        Flight(ThreatLedger.SweepSeries sweeps, LivingEntity owner, long committedTick) {
            this.sweeps = sweeps;
            this.owner = owner;
            this.committedTick = committedTick;
        }
    }

    private static final class Segment {
        final Sweep travelled;
        final Sweep unobstructed;
        final Entity first;
        final double firstContact;
        final AABB broadPhase;
        final boolean block;
        boolean canceled;
        Observation impact;

        Segment(AbstractArrow arrow, Sweep travelled, Sweep unobstructed, Entity first, boolean block) {
            this.travelled = travelled;
            this.unobstructed = unobstructed;
            this.first = first;
            this.block = block;
            firstContact = first != null ? distance(travelled, first.getBoundingBox()) : Double.POSITIVE_INFINITY;
            broadPhase = arrow.getBoundingBox().expandTowards(arrow.getDeltaMovement()).inflate(1);
        }
    }

    private record Counterfactual(Observation observation, double firstContact) {}

    public static Flight capture(AbstractArrow arrow, Flight flight, Vec3 from, Vec3 clippedEnd,
                                 EntityHitResult actualHit, boolean block) {
        if (!(arrow.level() instanceof ServerLevel level)) return flight;
        var ledger = ledger(level);
        if (flight != null && flight.terminal) return flight;
        if (Boolean.getBoolean(DISABLE_ARROW) || !ledger.isAdapterEnabled(ARROW)
                || !supported(arrow) || !(arrow.getOwner() instanceof LivingEntity owner) || !supportedOwner(owner)
                || flight != null && owner != flight.owner) {
            cancel(arrow, flight);
            return flight;
        }
        Vec3 rawEnd = from.add(arrow.getDeltaMovement());
        double travel = rawEnd.distanceToSqr(from);
        if (!Double.isFinite(travel) || travel < TIE || travel > 128 * 128) {
            cancel(arrow, flight);
            return flight;
        }
        long now = tick(level);
        Sweep travelled = new Sweep(from, clippedEnd, NATIVE_MARGIN);
        if (flight == null) {
            var sweeps = ledger.beginSweeps(new Source(ARROW, owner.getUUID(), arrow.getUUID(), level.dimension()), now, travelled);
            if (sweeps == null) return null;
            flight = new Flight(sweeps, owner, now);
        } else if (!ledger.nextSweep(flight.sweeps, now)) {
            cancel(arrow, flight);
            return flight;
        }
        flight.segment = new Segment(arrow, travelled, new Sweep(from, rawEnd, NATIVE_MARGIN),
                actualHit != null ? actualHit.getEntity() : null, block);
        return flight;
    }

    private static boolean supported(AbstractArrow arrow) {
        return (arrow.getClass() == Arrow.class || arrow.getClass() == SpectralArrow.class)
                && arrow.getPierceLevel() == 0 && !arrow.isNoPhysics() && !arrow.isRemoved()
                && !EntityFreezeManager.isFrozen(arrow) && !HomingArrows.isSpecial(arrow)
                && Double.isFinite(arrow.getBaseDamage()) && arrow.getBaseDamage() > 0;
    }

    private static boolean supportedOwner(LivingEntity owner) {
        EntityType<?> type = owner.getType();
        return owner.isAlive() && !owner.isRemoved() && (type == EntityType.SKELETON || type == EntityType.STRAY
                || type == EntityType.BOGGED || type == EntityType.PILLAGER);
    }

    public static boolean hurt(AbstractArrow arrow, Flight flight, Entity target, DamageSource source, BooleanSupplier original) {
        if (flight == null || flight.terminal || flight.segment == null || flight.segment.first != target
                || !(target instanceof ServerPlayer player) || source.getDirectEntity() != arrow
                || source.getEntity() != flight.owner || !arrowEnemy(flight.owner, player)) return original.getAsBoolean();
        DamageResult result = nativeHurt(player, source, flight.sweeps.key(), original);
        flight.segment.impact = result.observation();
        return result.accepted();
    }

    public static void impactCanceled(Flight flight) {
        if (flight != null && flight.segment != null) flight.segment.canceled = true;
    }

    public static void finish(AbstractArrow arrow, Flight flight) {
        if (flight == null || flight.terminal || !(arrow.level() instanceof ServerLevel level)) return;
        Segment segment = flight.segment;
        flight.segment = null;
        if (segment == null) {
            if (arrow.isRemoved() || arrow.getOwner() != flight.owner) cancel(arrow, flight);
            return;
        }
        long now = tick(level);
        List<Observation> observations = new ArrayList<>();
        if (segment.first instanceof ServerPlayer player && arrowEnemy(flight.owner, player)) {
            observations.add(segment.impact != null ? segment.impact
                    : outcome(player, Obstruction.UNKNOWN, Outcome.PROTECTED, Evidence.UNCONFIRMED));
        }
        if (arrow.getOwner() == flight.owner && !segment.canceled && !EntityFreezeManager.isFrozen(arrow)) {
            Counterfactual best = null;
            boolean tied = false;
            for (ServerPlayer player : movedPlayers(level)) {
                if (player == segment.first || !arrowEnemy(flight.owner, player)) continue;
                Counterfactual candidate = counterfactual(arrow, flight, player, segment, now, observations);
                if (candidate == null) continue;
                if (best == null || candidate.firstContact + TIE < best.firstContact) {
                    best = candidate;
                    tied = false;
                } else if (Math.abs(candidate.firstContact - best.firstContact) <= TIE) tied = true;
            }
            if (best != null && !tied) observations.add(best.observation);
        }
        boolean empty = observations.isEmpty() && !segment.block && segment.first == null && !segment.canceled
                && !arrow.isRemoved() && arrow.getOwner() == flight.owner;
        boolean resolved = ledger(level).resolveSweep(flight.sweeps, now, segment.travelled, empty,
                observations.toArray(Observation[]::new));
        if (!resolved) cancel(arrow, flight);
        else flight.terminal = !empty;
    }

    private static Counterfactual counterfactual(AbstractArrow arrow, Flight flight, ServerPlayer player, Segment segment,
                                                  long now, List<Observation> observations) {
        // Require a later server tick than launch to eliminate a move before commit in the same tick.
        Movement movement = exit(player, segment.unobstructed, Math.max(flight.committedTick + 1, now - 8));
        if (movement == null || !((ProjectileCollisionAccess) arrow).combatprototype$canHit(player)
                || !segment.broadPhase.intersects(movement.before())) return null;
        if (segment.block && !segment.travelled.intersects(movement.before())) {
            observations.add(outcome(player, Obstruction.BLOCK, Outcome.BLOCKED, Evidence.AUTHORITATIVE));
            return null;
        }
        double contact = distance(segment.travelled, movement.before());
        if (!Double.isFinite(contact)) return null;
        if (segment.first != null && (!Double.isFinite(segment.firstContact) || contact + TIE >= segment.firstContact)) {
            observations.add(outcome(player, Obstruction.OTHER_ENTITY, Outcome.BLOCKED, Evidence.AUTHORITATIVE));
            return null;
        }
        DamageSource damage = arrow.damageSources().arrow(arrow, flight.owner);
        if (player.isBlocking()) {
            observations.add(outcome(player, Obstruction.SHIELD, Outcome.BLOCKED, Evidence.UNCONFIRMED));
        } else if (canProveCounterfactual(player, damage)) return new Counterfactual(avoided(player, movement), contact);
        return null;
    }

    private static double distance(Sweep sweep, AABB box) {
        return box.inflate(NATIVE_MARGIN).clip(sweep.from(), sweep.to())
                .map(sweep.from()::distanceToSqr).orElse(Double.POSITIVE_INFINITY);
    }

    private static void cancel(AbstractArrow arrow, Flight flight) {
        if (flight == null || flight.terminal || !(arrow.level() instanceof ServerLevel level)) return;
        ledger(level).cancelSweeps(flight.sweeps, tick(level));
        flight.segment = null;
        flight.terminal = true;
    }

    private VanillaArrowThreats() {}
}
