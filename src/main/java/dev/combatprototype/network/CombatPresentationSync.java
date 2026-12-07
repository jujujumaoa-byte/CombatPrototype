package dev.combatprototype.network;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.BStepManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.network.CombatPresentationPayload.Action;
import dev.combatprototype.network.CombatPresentationPayload.Availability;
import dev.combatprototype.network.CombatPresentationPayload.Clock;
import dev.combatprototype.network.CombatPresentationPayload.Defense;
import dev.combatprototype.network.CombatPresentationPayload.Event;
import dev.combatprototype.network.CombatPresentationPayload.Feedback;
import dev.combatprototype.network.CombatPresentationPayload.Retired;
import dev.combatprototype.network.CombatPresentationPayload.Score;
import dev.combatprototype.network.CombatPresentationPayload.Subject;
import dev.combatprototype.threat.ThreatEvents;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Server-thread publication of confirmed presentation state and transient adapter events. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class CombatPresentationSync {
    private static final Map<MinecraftServer, Session<ServerPlayer>> SESSIONS = new ConcurrentHashMap<>();

    private CombatPresentationSync() {}

    public static void startAction(ServerPlayer player, ActionPhase next) {
        publishAction(player, null, next, "started", false);
    }

    public static void adoptRedirectedPunch(ServerPlayer player, ActionPhase next) {
        publishAction(player, null, next, "redirected", true);
    }

    public static void transitionAction(ServerPlayer player, ActionPhase previous, ActionPhase next, String reason) {
        if (previous != null) publishAction(player, previous, next, reason, false);
    }

    public static void endPunchAction(ServerPlayer player, String reason) {
        var session = onServerThread(player.server);
        var binding = session == null ? null : session.find(player.getUUID());
        if (binding != null && binding.action != null && binding.action.punch()) {
            transitionAction(player, binding.action, null, reason);
        }
    }

    public static void endMeleeAttackAction(ServerPlayer player, String reason) {
        var session = onServerThread(player.server);
        var binding = session == null ? null : session.find(player.getUUID());
        if (binding != null && binding.action != null && binding.action.meleeAttack()) {
            transitionAction(player, binding.action, null, reason);
        }
    }

    private static void publishAction(ServerPlayer player, ActionPhase previous, ActionPhase next, String reason,
                                      boolean adoptWindup) {
        try {
            var session = onServerThread(player.server);
            if (session == null || next != null && !isCurrentPlayer(player)) return;
            long now = ThreatEvents.now(player.server);
            var binding = previous == null ? bind(session, player, now) : session.find(player.getUUID());
            if (binding == null || !binding.matches(player, player.getId(), player.level().dimension())) return;
            if (adoptWindup) session.adoptRedirectedPunch(binding, now, next, payload -> broadcast(binding, payload));
            else session.updateAction(binding, now, previous, next, reason, payload -> broadcast(binding, payload));
        } catch (RuntimeException failure) {
            LogUtils.getLogger().debug("Unable to publish representative combat action for {}", player.getUUID(), failure);
        }
    }

    /** Publishes an already confirmed adapter event to its owner. */
    public static void sendOwner(ServerPlayer player, Function<Subject, Event> event) {
        sendAdapter(player, event, false);
    }

    /** Publishes already confirmed feedback to the owner and current trackers. Private events stay owner-only. */
    public static void sendTracked(ServerPlayer player, Function<Subject, Event> event) {
        sendAdapter(player, event, true);
    }

    private static void sendAdapter(ServerPlayer player, Function<Subject, Event> makeEvent, boolean tracked) {
        try {
            var session = onServerThread(player.server);
            if (session == null || !isCurrentPlayer(player)) return;
            if (!tracked && !CombatPresentation.supports(player, CombatPresentationPayload.TYPE)) return;
            long now = ThreatEvents.now(player.server);
            var binding = bind(session, player, now);
            Event event = makeEvent.apply(binding.subject);
            var payload = session.adapterFrame(binding, now, event);
            if (payload == null) return;
            if (tracked && event instanceof Feedback) broadcast(binding, payload);
            else CombatPresentation.send(player, payload);
        } catch (RuntimeException failure) {
            LogUtils.getLogger().debug("Unable to publish unified combat presentation for {}", player.getUUID(), failure);
        }
    }

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        SESSIONS.putIfAbsent(event.getServer(), new Session<>());
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        SESSIONS.remove(event.getServer());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        var session = SESSIONS.get(server);
        if (session == null) return;
        long now = ThreatEvents.now(server);
        var players = server.getPlayerList().getPlayers();
        if (session.advanceClock(now)) {
            Map<ResourceKey<Level>, CombatPresentationPayload> clocks = new HashMap<>();
            for (var player : players) {
                if (CombatPresentation.supports(player, CombatPresentationPayload.TYPE)) {
                    var clock = clocks.computeIfAbsent(player.level().dimension(),
                            dimension -> session.frame(dimension, now, new Clock()));
                    CombatPresentation.send(player, clock);
                }
            }
        }
        for (var player : players) {
            sample(session, player, now);
        }
    }

    private static void sample(Session<ServerPlayer> session, ServerPlayer player, long now) {
        var binding = session.find(player.getUUID());
        if (!isCurrentPlayer(player)) {
            if (binding != null && binding.player == player) retire(session, binding, now);
            return;
        }
        if (binding != null && !binding.matches(player, player.getId(), player.level().dimension())) {
            retire(session, binding, now);
            binding = null;
        }
        long start = BStepManager.protectionStarted(player);
        boolean emergency = start >= 0 && TimeStopManager.emergencyProtection(player);
        var current = protection(player, now, start, emergency);
        if (binding == null && current == null) return;
        if (binding == null) binding = bind(session, player, now);
        var scope = binding;
        session.syncPhase(scope, now, current, emergency, payload -> broadcast(scope, payload));
        session.expireAction(scope, now, current, emergency, payload -> broadcast(scope, payload));
    }

    @SubscribeEvent
    public static void startTracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer viewer) || !(event.getTarget() instanceof ServerPlayer player)
                || viewer == player || viewer.level() != player.level() || !isCurrentPlayer(player)
                || !CombatPresentation.supports(viewer, CombatPresentationPayload.TYPE)) return;
        var session = onServerThread(player.server);
        if (session == null) return;
        long now = ThreatEvents.now(player.server);
        long start = BStepManager.protectionStarted(player);
        var current = protection(player, now, start, start >= 0 && TimeStopManager.emergencyProtection(player));
        if (!player.serverLevel().getChunkSource().chunkMap.getPlayersWatching(player).contains(viewer)) return;
        var binding = current == null ? session.find(player.getUUID()) : bind(session, player, now);
        if (binding == null || !binding.matches(player, player.getId(), player.level().dimension())) return;
        if (current != null && !session.syncPhase(binding, now, current, false, payload -> broadcast(binding, payload))) {
            session.snapshot(binding, now, current, payload -> CombatPresentation.send(viewer, payload));
        }
        session.snapshotAction(binding, now, current, payload -> CombatPresentation.send(viewer, payload));
    }

    @SubscribeEvent
    public static void stopTracking(PlayerEvent.StopTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer viewer) || !(event.getTarget() instanceof ServerPlayer player)
                || viewer == player || viewer.level() != player.level()
                || !CombatPresentation.supports(viewer, CombatPresentationPayload.TYPE)) return;
        var session = onServerThread(player.server);
        if (session == null) return;
        var binding = session.find(player.getUUID());
        if (binding == null || !binding.matches(player, player.getId(), viewer.level().dimension())) return;
        var level = player.serverLevel();
        if (level.getEntity(player.getId()) == player && level.getChunkSource().chunkMap.getPlayersWatching(player).contains(viewer))
            return;
        CombatPresentation.send(viewer, session.frame(binding.dimension, ThreatEvents.now(player.server),
                new Retired(binding.subject)));
    }

    @SubscribeEvent
    public static void leave(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getLevel() instanceof ServerLevel level)
            retireMatching(player, level.dimension());
    }

    @SubscribeEvent
    public static void changedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.level().dimension().equals(event.getTo()))
            retireMatching(player, event.getFrom());
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) retireMatching(player, player.level().dimension());
    }

    private static Session<ServerPlayer> onServerThread(MinecraftServer server) {
        return server.isSameThread() ? SESSIONS.get(server) : null;
    }

    private static boolean isCurrentPlayer(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.hasDisconnected()
                && player.server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private static Binding<ServerPlayer> bind(Session<ServerPlayer> session, ServerPlayer player, long now) {
        var dimension = player.level().dimension();
        var binding = session.find(player.getUUID());
        if (binding != null) {
            if (binding.matches(player, player.getId(), dimension)) return binding;
            retire(session, binding, now);
        }
        return session.bind(player, player.getUUID(), player.getId(), dimension);
    }

    private static void retireMatching(ServerPlayer player, ResourceKey<Level> dimension) {
        var session = onServerThread(player.server);
        if (session == null) return;
        var binding = session.find(player.getUUID());
        if (binding != null && binding.matches(player, player.getId(), dimension))
            retire(session, binding, ThreatEvents.now(player.server));
    }

    private static void retire(Session<ServerPlayer> session, Binding<ServerPlayer> binding, long now) {
        if (binding.action != null) session.updateAction(binding, now, binding.action, null, "retired",
                payload -> broadcast(binding, payload));
        if (session.remove(binding)) broadcast(binding, session.frame(binding.dimension, now, new Retired(binding.subject)));
    }

    private static void broadcast(Binding<ServerPlayer> binding, CombatPresentationPayload payload) {
        var owner = binding.player;
        var level = owner.server.getLevel(binding.dimension);
        if (level == null) return;
        if (owner.level() == level && owner.connection != null && owner.connection.getPlayer() == owner)
            CombatPresentation.send(owner, payload);
        if (level.getEntity(binding.subject.entityId()) != owner) return;
        for (var viewer : level.getChunkSource().chunkMap.getPlayersWatching(owner)) {
            if (viewer != owner && viewer.level() == level) CombatPresentation.send(viewer, payload);
        }
    }

    private static Protection protection(ServerPlayer player, long now, long start, boolean emergency) {
        int remaining = start < 0 ? 0 : BStepManager.protectionRemaining(player);
        return Protection.sample(now, start, remaining, emergency);
    }

    /** The confirmed B-step protection phase. Damage coverage is specific to the B-step source. */
    record Protection(long start, long end) {
        static Protection sample(long now, long start, int remaining, boolean emergency) {
            return !emergency && start >= 0 && start <= now && remaining > 0 ? new Protection(start, now + remaining) : null;
        }

        Defense defense(Subject subject, long now, boolean active, String reason) {
            return new Defense(subject, start + 1, "b_step", start, active ? end : Math.min(now, end), active, reason);
        }

        Action action(Subject subject, long now, boolean active, String reason) {
            return new Action(subject, start + 1, "b_step", "protection", start,
                    active ? end : Math.min(now, end), active, reason);
        }
    }

    public record ActionPhase(long instanceId, String actionId, String phase, long startTick, long endTickExclusive) {
        boolean currentAt(long now) {
            return instanceId > 0 && startTick >= 0 && startTick <= now && now < endTickExclusive;
        }

        boolean stepWithoutProtection(Protection protection) {
            return step() && (protection == null || protection.start() != startTick);
        }

        boolean punch() {
            return actionId.startsWith("ux03_punch_") && !actionId.equals("ux03_punch_charge");
        }

        boolean meleeAttack() {
            return punch() || actionId.equals("ux03_sword_sweep") && !phase.equals("active");
        }

        private boolean step() {
            return actionId.startsWith("ux03_b_step_");
        }

        String group() {
            return punch() ? "punch" : step() ? "step" : actionId;
        }

        Action wire(Subject subject, long now, boolean active, String reason) {
            return new Action(subject, instanceId, actionId, phase, startTick,
                    active ? endTickExclusive : Math.min(now, endTickExclusive), active, reason);
        }
    }

    static final class Session<P> {
        private final UUID id = UUID.randomUUID();
        private final Map<UUID, Binding<P>> bindings = new HashMap<>();
        private long sequence;
        private long generation;
        private long lastClock = -1;

        boolean advanceClock(long now) {
            if (now <= lastClock) return false;
            lastClock = now;
            return true;
        }

        CombatPresentationPayload frame(ResourceKey<Level> dimension, long now, Event event) {
            return new CombatPresentationPayload(id, dimension.location(), ++sequence, now, event);
        }

        CombatPresentationPayload adapterFrame(Binding<P> binding, long now, Event event) {
            Subject subject = switch (event) {
                case Availability value -> value.subject();
                case Feedback value -> value.subject();
                case Score value -> value.subject();
                case null, default -> null;
            };
            if (!binding.subject.equals(subject) || find(subject.entityUuid()) != binding) return null;
            return frame(binding.dimension, now, event);
        }

        void updateAction(Binding<P> binding, long now, ActionPhase expected, ActionPhase next, String reason,
                          Consumer<CombatPresentationPayload> send) {
            updateAction(binding, now, expected, next, reason, false, send);
        }

        void adoptRedirectedPunch(Binding<P> binding, long now, ActionPhase next, Consumer<CombatPresentationPayload> send) {
            if (next.punch() && next.phase().equals("windup")) {
                updateAction(binding, now, null, next, "redirected", true, send);
            }
        }

        private void updateAction(Binding<P> binding, long now, ActionPhase expected, ActionPhase next, String reason,
                                  boolean adoptWindup, Consumer<CombatPresentationPayload> send) {
            if (find(binding.subject.entityUuid()) != binding) return;
            var previous = binding.action;
            if (expected != null && previous != expected) return;
            boolean continued = expected != null && next != null;
            if (next != null) {
                if (!next.currentAt(now)) return;
                String group = next.group();
                if (continued) {
                    if (!group.equals(expected.group()) || next.instanceId() != expected.instanceId()
                            || next.startTick() < expected.startTick()) return;
                } else if (next.startTick() < binding.latestActionStart || !adoptWindup && next.startTick() != now
                        || next.instanceId() <= binding.actionInstances.getOrDefault(group, 0L)) return;
                binding.actionInstances.put(group, next.instanceId());
                binding.latestActionStart = next.startTick();
            }
            binding.action = next;
            if (previous != null && !continued) {
                send.accept(frame(binding.dimension, now, previous.wire(binding.subject, now, false,
                        expected == null ? "replaced" : reason)));
            }
            if (next != null) send.accept(frame(binding.dimension, now, next.wire(binding.subject, now, true, reason)));
        }

        void expireAction(Binding<P> binding, long now, Protection protection, boolean emergency,
                          Consumer<CombatPresentationPayload> send) {
            var action = binding.action;
            if (action == null) return;
            if (now >= action.endTickExclusive()) updateAction(binding, now, action, null, "expired", send);
            else if (action.stepWithoutProtection(protection)) {
                updateAction(binding, now, action, null, emergency ? "emergency_override" : "invalidated", send);
            }
        }

        void snapshotAction(Binding<P> binding, long now, Protection protection, Consumer<CombatPresentationPayload> send) {
            var action = binding.action;
            if (find(binding.subject.entityUuid()) == binding && action != null && action.currentAt(now)
                    && !action.stepWithoutProtection(protection)) {
                send.accept(frame(binding.dimension, now, action.wire(binding.subject, now, true, "confirmed")));
            }
        }

        void snapshot(Binding<P> binding, long now, Protection protection, Consumer<CombatPresentationPayload> send) {
            if (protection != null && protection.start() <= now && now < protection.end())
                publishPhase(binding, now, protection, true, "confirmed", send);
        }

        boolean syncPhase(Binding<P> binding, long now, Protection current, boolean emergency,
                          Consumer<CombatPresentationPayload> send) {
            var previous = binding.protection;
            if (find(binding.subject.entityUuid()) != binding || Objects.equals(previous, current)) return false;
            binding.protection = current;
            if (previous != null) {
                String reason = now >= previous.end() ? "expired" : emergency ? "emergency_override" : "invalidated";
                publishPhase(binding, now, previous, false, reason, send);
            }
            snapshot(binding, now, current, send);
            return true;
        }

        private void publishPhase(Binding<P> binding, long now, Protection protection, boolean active, String reason,
                                  Consumer<CombatPresentationPayload> send) {
            if (find(binding.subject.entityUuid()) != binding) return;
            send.accept(frame(binding.dimension, now, protection.defense(binding.subject, now, active, reason)));
            send.accept(frame(binding.dimension, now, protection.action(binding.subject, now, active, reason)));
        }

        Binding<P> find(UUID uuid) {
            return bindings.get(uuid);
        }

        Binding<P> bind(P player, UUID uuid, int entityId, ResourceKey<Level> dimension) {
            var binding = new Binding<>(player, dimension, new Subject(entityId, uuid, ++generation));
            bindings.put(uuid, binding);
            return binding;
        }

        boolean remove(Binding<P> binding) {
            return bindings.remove(binding.subject.entityUuid(), binding);
        }
    }

    static final class Binding<P> {
        final P player;
        final ResourceKey<Level> dimension;
        final Subject subject;
        Protection protection;
        ActionPhase action;
        long latestActionStart;
        final Map<String, Long> actionInstances = new HashMap<>();

        Binding(P player, ResourceKey<Level> dimension, Subject subject) {
            this.player = player;
            this.dimension = dimension;
            this.subject = subject;
        }

        boolean matches(P candidate, int entityId, ResourceKey<Level> candidateDimension) {
            return player == candidate && subject.entityId() == entityId && dimension.equals(candidateDimension);
        }
    }
}
