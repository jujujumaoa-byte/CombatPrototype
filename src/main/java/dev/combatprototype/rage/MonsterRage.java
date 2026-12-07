package dev.combatprototype.rage;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.OrdinaryActionEvent;
import dev.combatprototype.attack.OrdinaryActionEvent.Action;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.control.StunManager.ControlLease;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class MonsterRage {
    private static final TagKey<EntityType<?>> EXCLUDED = tag("rage_excluded");
    private static final TagKey<EntityType<?>> HEAVY = tag("rage_heavy");
    private static final TagKey<EntityType<?>> ELITE = tag("rage_elite");
    private static final TagKey<EntityType<?>> ORDINARY = tag("rage_ordinary");
    private static final TagKey<EntityType<?>> LIGHT = tag("rage_light");
    private static final Map<MinecraftServer, Runtime> SERVERS = new ConcurrentHashMap<>();

    public enum Move {
        NEUTRAL_FIST(20), FORWARD_FIST(25), SIDE_FIST(20), BACK_FIST(10), SPRINT_FIST(35),
        FULL_CHARGED_FIST(45), SWORD_SWEEP(20), SWORD_THRUST(25), SWORD_RETREAT(10);

        private final int baseRage;

        Move(int baseRage) { this.baseRage = baseRage; }

        public int baseRage() { return baseRage; }

        boolean lightFist(double creditedRage) {
            return switch (this) {
                case NEUTRAL_FIST, FORWARD_FIST, SIDE_FIST, BACK_FIST -> true;
                case FULL_CHARGED_FIST -> creditedRage < baseRage;
                default -> false;
            };
        }
    }

    public enum Tier {
        LIGHT(120), ORDINARY(100), ELITE(85), HEAVY(70);

        private final int cap;

        Tier(int cap) { this.cap = cap; }

        public int cap() { return cap; }
    }

    public enum PressureGate { OPEN, WARNING_LOCK, SUPERARMOR }

    public record Snapshot(double rage, Tier tier, PressureGate gate, long lastPressureTick, int repeatingPlayers) {}

    /** Synchronous upward cap edge. Ticket 08 owns scheduling and entering the warning lock. */
    public static final class Full extends Event {
        private final LivingEntity core;
        private final Action action;
        private final Move move;
        private final Snapshot snapshot;

        private Full(LivingEntity core, Action action, Move move, Snapshot snapshot) {
            this.core = core;
            this.action = action;
            this.move = move;
            this.snapshot = snapshot;
        }

        public LivingEntity core() { return core; }
        public Action action() { return action; }
        public Move move() { return move; }
        public Snapshot snapshot() { return snapshot; }
    }

    private enum Settlement { INTERRUPT, REVOLT, COUNTERBREAK }

    private static final class Runtime {
        final Map<LivingEntity, Target> targets = new IdentityHashMap<>();
        final RageAttackLedger<Action> contacts = new RageAttackLedger<>();
    }

    private static final class Target {
        final ServerLevel level;
        final RageState state;
        ControlLease ordinary;
        UUID revolt;
        long leaseEpoch;

        Target(ServerLevel level, Tier tier) {
            this.level = level;
            state = new RageState(tier, level.getGameTime());
        }

        void releaseOrdinary() {
            leaseEpoch++;
            var previous = ordinary;
            ordinary = null;
            if (previous != null) previous.close();
        }

        int ordinaryRemaining() {
            while (ordinary != null) {
                var current = ordinary;
                int remaining = current.remainingTicks();
                if (ordinary != current) continue;
                if (remaining == 0) ordinary = null;
                return remaining;
            }
            return 0;
        }
    }

    /** Credits one effective, legal ordinary contact with a canonical core during the committed action. */
    public static int press(Action action, LivingEntity core, Move move, int baseStaggerTicks) {
        return credit(action, core, move, baseStaggerTicks, move.baseRage());
    }

    /** Partial and full charged fist share a category; the override is only for that move. */
    public static int press(Action action, LivingEntity core, Move move, int baseStaggerTicks, double baseRage) {
        if (move != Move.FULL_CHARGED_FIST || !Double.isFinite(baseRage) || baseRage < 20 || baseRage > 45)
            throw new IllegalArgumentException("Charged fist base rage must be within [20, 45]");
        return credit(action, core, move, baseStaggerTicks, baseRage);
    }

    private static int credit(Action action, LivingEntity core, Move move, int baseTicks, double baseRage) {
        ServerLevel level = serverLevel(core);
        if (level == null || action.player().level() != level) return 0;
        Runtime runtime = SERVERS.get(level.getServer());
        if (runtime == null) return 0;
        Tier tier = tier(core);
        Target target = existing(runtime, core, level, tier);
        if (tier == null || !runtime.contacts.reserve(action.attackId(), action, core.getUUID())) return 0;
        if (target == null) {
            target = new Target(level, tier);
            runtime.targets.put(core, target);
        }
        var credited = target.state.press(action.player().getUUID(), move, baseRage, level.getGameTime());
        if (credited == null) return 0;
        int ticks = tier == Tier.HEAVY && move.lightFist(baseRage) && core instanceof IronGolem golem
                && golem.getAttackAnimationTick() > 0 ? 0 : target.state.ordinaryTicks(baseTicks);
        if (credited.fullEdge()) NeoForge.EVENT_BUS.post(new Full(core, action, move, snapshot(target.state)));
        return ticks;
    }

    public static int ordinaryStagger(LivingEntity core, int baseStaggerTicks) {
        var snapshot = snapshot(core);
        if (snapshot == null || snapshot.gate() != PressureGate.OPEN) return 0;
        return RageState.ordinaryTicks(snapshot.tier(), snapshot.rage(), baseStaggerTicks);
    }

    /** Applies already-scaled ordinary ticks, leaving unrelated control leases untouched. */
    public static void applyOrdinaryStagger(LivingEntity core, int ticks) {
        if (ticks <= 0) return;
        ServerLevel level = serverLevel(core);
        if (level == null) return;
        Tier tier = tier(core);
        Runtime runtime = SERVERS.get(level.getServer());
        Target target = existing(runtime, core, level, tier);
        if (tier == null) return;
        if (runtime == null) runtime = SERVERS.computeIfAbsent(level.getServer(), ignored -> new Runtime());
        if (target == null) {
            target = new Target(level, tier);
            runtime.targets.put(core, target);
        }
        target.state.advance(level.getGameTime());
        long epoch = target.leaseEpoch;
        if (target.ordinaryRemaining() >= ticks || !canHold(runtime, core, target, epoch)) return;
        var replacement = StunManager.holdForKeepingImpulse(core, ticks);
        if (replacement == null) return;
        if (target.ordinaryRemaining() >= ticks || !canHold(runtime, core, target, epoch)) {
            replacement.close();
            return;
        }
        var previous = target.ordinary;
        target.ordinary = replacement;
        if (previous != null) previous.close();
    }

    public static Snapshot snapshot(LivingEntity core) {
        ServerLevel level = serverLevel(core);
        if (level == null) return null;
        Tier tier = tier(core);
        Target target = existing(SERVERS.get(level.getServer()), core, level, tier);
        if (tier == null) return null;
        if (target == null) return new Snapshot(0, tier, PressureGate.OPEN, -1, 0);
        target.state.advance(level.getGameTime());
        return snapshot(target.state);
    }

    /** Ticket 08 closes the gate at warning start and reopens it when ordinary pressure is permitted. */
    public static boolean setPressureGate(LivingEntity core, PressureGate gate) {
        Objects.requireNonNull(gate);
        ServerLevel level = serverLevel(core);
        if (level == null) return false;
        Tier tier = tier(core);
        Runtime runtime = SERVERS.get(level.getServer());
        Target target = existing(runtime, core, level, tier);
        if (tier == null || target != null && target.revolt != null) return false;
        if (target == null) {
            if (gate == PressureGate.OPEN) return true;
            if (runtime == null) runtime = SERVERS.computeIfAbsent(level.getServer(), ignored -> new Runtime());
            target = new Target(level, tier);
            runtime.targets.put(core, target);
        }
        target.state.setGate(gate, level.getGameTime());
        if (gate != PressureGate.OPEN) target.releaseOrdinary();
        return true;
    }

    public static boolean interruptToFortyPercent(LivingEntity core) { return settle(core, null, Settlement.INTERRUPT); }

    public static boolean resetOnRevolt(LivingEntity core) { return settle(core, null, Settlement.REVOLT); }

    public static boolean resetOnCounterbreak(LivingEntity core) { return settle(core, null, Settlement.COUNTERBREAK); }

    static boolean lockRevolt(LivingEntity core, UUID id) {
        var target = revoltTarget(core);
        if (target == null || target.revolt != null || target.state.gate() != PressureGate.OPEN
                || target.state.rage() < target.state.tier().cap()) return false;
        target.revolt = id;
        target.state.setGate(PressureGate.WARNING_LOCK, target.level.getGameTime());
        target.releaseOrdinary();
        return true;
    }

    static boolean ownsRevolt(LivingEntity core, UUID id) {
        var target = revoltTarget(core);
        return target != null && id.equals(target.revolt);
    }

    static boolean interruptRevolt(LivingEntity core, UUID id) { return settle(core, id, Settlement.INTERRUPT); }

    static boolean decideRevolt(LivingEntity core, UUID id) { return settle(core, id, Settlement.REVOLT); }

    static boolean breakRevolt(LivingEntity core, UUID id) { return settle(core, id, Settlement.COUNTERBREAK); }

    static void releaseRevolt(LivingEntity core, ServerLevel level, UUID id) {
        var runtime = SERVERS.get(level.getServer());
        var target = runtime == null ? null : runtime.targets.get(core);
        if (target == null || target.level != level || !id.equals(target.revolt)) return;
        target.revolt = null;
        target.state.setGate(PressureGate.OPEN, level.getGameTime());
    }

    private static Target revoltTarget(LivingEntity core) {
        ServerLevel level = serverLevel(core);
        return level == null ? null : existing(SERVERS.get(level.getServer()), core, level, tier(core));
    }

    private static boolean settle(LivingEntity core, UUID id, Settlement settlement) {
        Target target = revoltTarget(core);
        if (target == null || !Objects.equals(id, target.revolt)) return false;
        long now = target.level.getGameTime();
        boolean settled = switch (settlement) {
            case INTERRUPT -> target.state.interrupt(now);
            case REVOLT -> target.state.revolt(now);
            case COUNTERBREAK -> target.state.counterbreak(now);
        };
        if (settled) {
            if (settlement != Settlement.REVOLT) target.revolt = null;
            target.releaseOrdinary();
        }
        return settled;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void committed(OrdinaryActionEvent.Committed event) {
        Action action = event.action;
        ServerLevel level = serverLevel(action.player());
        if (level != null) SERVERS.computeIfAbsent(level.getServer(), ignored -> new Runtime())
                .contacts.committed(action.attackId(), action);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void finished(OrdinaryActionEvent.Finished event) {
        Action action = event.action;
        var server = action.player().server;
        if (!server.isSameThread()) return;
        Runtime runtime = SERVERS.get(server);
        if (runtime != null) runtime.contacts.finished(action.attackId(), action);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        Runtime runtime = SERVERS.get(event.getServer());
        if (runtime == null) return;
        runtime.contacts.pruneAbandoned();
        for (LivingEntity core : new ArrayList<>(runtime.targets.keySet())) {
            Target target = existing(runtime, core, serverLevel(core), tier(core));
            if (target == null) continue;
            target.state.advance(target.level.getGameTime());
            if (target.ordinaryRemaining() == 0 && target.state.idle()) runtime.targets.remove(core, target);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) {
        if (!event.isCanceled() && event.getEntity().level() instanceof ServerLevel level) forget(level, event.getEntity());
    }

    @SubscribeEvent
    public static void leave(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof LivingEntity core) forget(level, core);
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        Runtime runtime = SERVERS.remove(event.getServer());
        if (runtime != null) for (Target target : runtime.targets.values()) target.releaseOrdinary();
    }

    private static Target existing(Runtime runtime, LivingEntity core, ServerLevel level, Tier tier) {
        if (runtime == null) return null;
        Target target = runtime.targets.get(core);
        if (target == null || target.level == level && target.state.tier() == tier) return target;
        runtime.targets.remove(core);
        target.releaseOrdinary();
        return null;
    }

    private static void forget(ServerLevel level, LivingEntity core) {
        if (!level.getServer().isSameThread()) return;
        Runtime runtime = SERVERS.get(level.getServer());
        if (runtime == null) return;
        Target target = runtime.targets.get(core);
        if (target != null && target.level == level && runtime.targets.remove(core, target)) target.releaseOrdinary();
    }

    private static boolean canHold(Runtime runtime, LivingEntity core, Target target, long epoch) {
        return target.leaseEpoch == epoch && runtime.targets.get(core) == target && core.level() == target.level
                && tier(core) == target.state.tier() && target.state.gate() == PressureGate.OPEN
                && target.state.rage() < target.state.tier().cap();
    }

    private static Snapshot snapshot(RageState state) {
        return new Snapshot(state.rage(), state.tier(), state.gate(), state.lastPressureTick(), state.repeatingPlayers());
    }

    private static ServerLevel serverLevel(LivingEntity core) {
        return core != null && core.level() instanceof ServerLevel level && level.getServer().isSameThread() ? level : null;
    }

    private static Tier tier(LivingEntity core) {
        if (!core.isAlive() || core.isRemoved() || core.isSpectator() || core instanceof Player || core instanceof ArmorStand
                || core instanceof EnderDragon || core instanceof WitherBoss) return null;
        var type = core.getType();
        if (type.is(Tags.EntityTypes.BOSSES) || type.is(EXCLUDED)) return null;
        if (type.is(HEAVY)) return Tier.HEAVY;
        if (type.is(ELITE)) return Tier.ELITE;
        if (type.is(ORDINARY)) return Tier.ORDINARY;
        if (type.is(LIGHT)) return Tier.LIGHT;
        return null;
    }

    private static TagKey<EntityType<?>> tag(String name) {
        return TagKey.create(Registries.ENTITY_TYPE, ResourceLocation.fromNamespaceAndPath(CombatMod.ID, name));
    }

    private MonsterRage() {}
}
