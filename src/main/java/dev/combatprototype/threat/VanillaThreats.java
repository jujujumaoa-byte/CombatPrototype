package dev.combatprototype.threat;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.BStepManager;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.PerfectDodgeManager;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.mixin.LivingEntityDamageAccess;
import dev.combatprototype.mixin.ServerPlayerDodgeAccess;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static dev.combatprototype.threat.ThreatEvent.*;

/** Native evidence plumbing shared by the 23a providers. No scoring or damage is issued here. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class VanillaThreats {
    public static final String GOLEM = "vanilla/iron_golem";
    public static final String ARROW = "vanilla/arrow";
    public static final String MELEE = "vanilla/melee";
    private static final int HISTORY_TICKS = 10;
    private static final Map<ServerPlayer, Deque<Movement>> MOVEMENT = new HashMap<>();
    private static final ThreadLocal<Attempt> ATTEMPT = new ThreadLocal<>();

    private static final class Attempt {
        final ServerPlayer player;
        final DamageSource source;
        final Key key;
        long bStepTick = -1;
        boolean damageSettled;

        Attempt(ServerPlayer player, DamageSource source, Key key) {
            this.player = player;
            this.source = source;
            this.key = key;
        }
    }

    record DamageResult(boolean accepted, Observation observation) {}

    static long tick(ServerLevel level) {
        return level.getServer().overworld().getGameTime();
    }

    static ThreatLedger ledger(ServerLevel level) {
        return ThreatEvents.ledger(level.getServer());
    }

    static boolean friendly(LivingEntity attacker, ServerPlayer player) {
        return attacker == player || attacker.level() != player.level() || attacker.isAlliedTo(player)
                || player.isAlliedTo(attacker)
                || attacker instanceof OwnableEntity owned && player.getUUID().equals(owned.getOwnerUUID())
                || attacker instanceof Player other && (!player.server.isPvpAllowed()
                        || !other.canHarmPlayer(player) || !player.canHarmPlayer(other));
    }

    static boolean arrowEnemy(LivingEntity owner, ServerPlayer player) {
        return owner.isAlive() && !owner.isRemoved() && !friendly(owner, player);
    }

    static boolean vulnerableTarget(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator()
                && !player.getAbilities().invulnerable && !EntityFreezeManager.isFrozen(player);
    }

    static boolean higherImmunity(ServerPlayer player, DamageSource source) {
        return TimeStopManager.isOwnerActive(player) || EvasiveEffects.immuneTo(player, source)
                || ParryManager.ordinaryPhaseProtects(player, source);
    }

    static boolean canProveCounterfactual(ServerPlayer player, DamageSource source) {
        if (!vulnerableTarget(player) || higherImmunity(player, source) || ParryManager.basicStartupProtects(player, source)
                || ((ServerPlayerDodgeAccess) player).combatprototype$spawnInvulnerability() > 0
                || player.invulnerableTime > 10 || player.isBlocking()) return false;
        var resistance = player.getEffect(MobEffects.DAMAGE_RESISTANCE);
        if (resistance != null && resistance.getAmplifier() >= 4
                && !source.is(DamageTypeTags.BYPASSES_RESISTANCE) && !source.is(DamageTypeTags.BYPASSES_EFFECTS)) return false;
        try (var ignored = PerfectDodgeManager.incoming(player, source)) {
            return !player.isInvulnerableTo(source);
        }
    }

    /** Called at the existing B cancellation, after its actual damage, cooldown and shield checks. */
    public static void observeBStep(ServerPlayer player, DamageSource source) {
        Attempt attempt = ATTEMPT.get();
        if (attempt != null && attempt.player == player && attempt.source == source)
            attempt.bStepTick = BStepManager.protectionStarted(player);
    }

    public static Key currentContact(ServerPlayer player, DamageSource source) {
        Attempt attempt = ATTEMPT.get();
        return attempt != null && attempt.player == player && attempt.source == source ? attempt.key : null;
    }

    @SubscribeEvent
    public static void damageSettled(LivingDamageEvent.Post event) {
        Attempt attempt = ATTEMPT.get();
        if (attempt != null && attempt.player == event.getEntity() && attempt.source == event.getSource()
                && (event.getNewDamage() > 0 || event.getReduction(DamageContainer.Reduction.ABSORPTION) > 0))
            attempt.damageSettled = true;
    }

    static DamageResult nativeHurt(ServerPlayer player, DamageSource source, Key key, BooleanSupplier original) {
        long now = tick(player.serverLevel());
        AABB box = player.getBoundingBox();
        float health = player.getHealth();
        float absorption = player.getAbsorptionAmount();
        boolean shield = ((LivingEntityDamageAccess) player).combatprototype$blocked(source);
        boolean immune = higherImmunity(player, source);
        Attempt previous = ATTEMPT.get();
        Attempt current = new Attempt(player, source, key);
        ATTEMPT.set(current);
        boolean accepted;
        try {
            accepted = original.getAsBoolean();
        } finally {
            if (previous == null) ATTEMPT.remove();
            else ATTEMPT.set(previous);
        }
        Observation result;
        if (current.damageSettled && (player.getHealth() < health || player.getAbsorptionAmount() < absorption))
            result = outcome(player, Obstruction.CLEAR, Outcome.HIT, Evidence.AUTHORITATIVE);
        else if (immune) result = outcome(player, Obstruction.CLEAR, Outcome.HIGHER_IMMUNITY, Evidence.AUTHORITATIVE);
        else if (shield) result = outcome(player, Obstruction.SHIELD, Outcome.BLOCKED, Evidence.AUTHORITATIVE);
        else if (current.bStepTick >= 0)
            result = new Observation(player.getUUID(), Relationship.HOSTILE, Obstruction.CLEAR,
                    Outcome.B_STEP_IMMUNE, Evidence.PRE_IMMUNITY_COLLISION, new Movement(now, box, box), current.bStepTick);
        else result = outcome(player, Obstruction.UNKNOWN, Outcome.PROTECTED, Evidence.AUTHORITATIVE);
        return new DamageResult(accepted, result);
    }

    static Observation outcome(ServerPlayer player, Obstruction obstruction, Outcome outcome, Evidence evidence) {
        return new Observation(player.getUUID(), Relationship.HOSTILE, obstruction, outcome, evidence, null, -1);
    }

    static Observation avoided(ServerPlayer player, Movement move) {
        return new Observation(player.getUUID(), Relationship.HOSTILE, Obstruction.CLEAR,
                Outcome.GEOMETRIC_AVOIDANCE, Evidence.GEOMETRIC_COUNTERFACTUAL, move, -1);
    }

    public static void forgetWalk(ServerPlayer player) {
        MOVEMENT.remove(player);
    }

    /** Only called for the accepted branch of the vanilla position-packet check. */
    public static void acceptedWalk(ServerPlayer player, Vec3 motion, AABB before, boolean grounded) {
        if (!grounded || !vulnerableTarget(player) || player.isPassenger() || player.isSleeping()
                || player.isFallFlying() || player.isInWater() || player.isInLava() || player.noPhysics
                || player.hurtMarked || player.hurtTime > 0 || player.currentImpulseImpactPos != null
                || Math.abs(motion.y) > .6 || motion.horizontalDistanceSqr() > 1.5 * 1.5) {
            forgetWalk(player);
            return;
        }
        if (motion.horizontalDistanceSqr() < 1.0E-8) {
            if (Math.abs(motion.y) > 1.0E-5) forgetWalk(player);
            return;
        }
        AABB after = player.getBoundingBox();
        if (!sameBox(before.move(motion), after)) {
            forgetWalk(player);
            return;
        }
        remember(player, new Movement(tick(player.serverLevel()), before, after));
    }

    public static void recordBStep(ServerPlayer player, Movement movement) {
        if (vulnerableTarget(player)) remember(player, movement);
    }

    private static void remember(ServerPlayer player, Movement move) {
        Deque<Movement> history = MOVEMENT.computeIfAbsent(player, ignored -> new ArrayDeque<>());
        Movement previous = history.peekLast();
        if (previous != null && !sameBox(previous.after(), move.before())) history.clear();
        if (history.size() >= 24) history.removeFirst();
        history.addLast(move);
    }

    static List<ServerPlayer> movedPlayers(ServerLevel level) {
        return MOVEMENT.keySet().stream().filter(player -> player.level() == level).toList();
    }

    static Movement exit(ServerPlayer player, Geometry geometry, long earliest) {
        Deque<Movement> history = MOVEMENT.get(player);
        AABB actual = player.getBoundingBox();
        if (history == null || geometry.intersects(actual) || !sameBox(history.getLast().after(), actual)) return null;
        AABB next = actual;
        for (var it = history.descendingIterator(); it.hasNext();) {
            Movement move = it.next();
            if (move.tick() < earliest || !sameBox(move.after(), next)) break;
            if (geometry.intersects(move.before())) return new Movement(move.tick(), move.before(), actual, move.bStepStartedTick());
            next = move.before();
        }
        return null;
    }

    private static boolean sameBox(AABB a, AABB b) {
        double tolerance = 1.0E-5;
        return Math.abs(a.minX - b.minX) < tolerance && Math.abs(a.minY - b.minY) < tolerance
                && Math.abs(a.minZ - b.minZ) < tolerance && Math.abs(a.maxX - b.maxX) < tolerance
                && Math.abs(a.maxY - b.maxY) < tolerance && Math.abs(a.maxZ - b.maxZ) < tolerance;
    }

    @SubscribeEvent
    public static void leave(EntityLeaveLevelEvent event) {
        Entity entity = event.getEntity();
        if (entity instanceof ServerPlayer player) forgetWalk(player);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        long limit = tick(event.getServer().overworld()) - HISTORY_TICKS;
        MOVEMENT.entrySet().removeIf(entry -> {
            if (entry.getKey().server != event.getServer()) return false;
            entry.getValue().removeIf(move -> move.tick() < limit);
            return entry.getValue().isEmpty();
        });
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent event) {
        MOVEMENT.keySet().removeIf(player -> player.server == event.getServer());
        ATTEMPT.remove();
    }

    private VanillaThreats() {}
}
