package dev.combatprototype.visuals.presentation;

import dev.combatprototype.network.CombatPresentationPayload;
import dev.combatprototype.visuals.VisualsMod;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.network.Connection;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/** Client-thread entry points for shared combat presentation. */
@EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT)
public final class CombatPresentationClient {
    public enum Channel { ACTION, DEFENSE }
    public enum Status { UNKNOWN, PENDING, ACTIVE, INACTIVE }

    public record Subject(int entityId, UUID uuid, long generation) {}
    public record Phase(long instanceId, String kind, String phase, long startTick, long endTickExclusive,
                        boolean active, String reason) {}

    /** Only an active frame carries a lease. The phase and lease are absent for UNKNOWN. */
    public record Frame(Status status, Phase phase, long verifiedTick, Lease lease) {
        static Frame unknown() {
            return new Frame(Status.UNKNOWN, null, -1, null);
        }

        public long elapsedTicks() {
            return status == Status.ACTIVE ? verifiedTick - phase.startTick() : 0;
        }

        public long remainingTicks() {
            return status == Status.ACTIVE ? phase.endTickExclusive() - verifiedTick : 0;
        }
    }

    public record Receipt<T>(Subject subject, long serverTick, T event) {}

    /** A receipt for a specific input. Eligibility describes the input that was evaluated. */
    public record Availability(String actionId, String eligibility, String reason, long cooldownEndTick) {}
    public record Feedback(long instanceId, long phaseId, String result, int targetEntityId) {}
    public record Score(long scoreSequence, String cause, int delta, String settlement, long reinforcementId) {}

    /** Identity token for the current phase and local renderer lifetime. Acquire a fresh token after invalidation. */
    public static final class Lease {
        private final Subject subject;
        private final Channel channel;
        private final String kind;

        Lease(Subject subject, Channel channel, String kind) {
            this.subject = subject;
            this.channel = channel;
            this.kind = kind;
        }

        public Subject subject() { return subject; }
        public Channel channel() { return channel; }
        public String kind() { return kind; }
    }

    private static final CombatPresentationState STATE = new CombatPresentationState();
    private static final Set<LayerSlot> ATTACHED = new HashSet<>();
    private static ClientPacketListener connection;
    private static ClientPacketListener loggedOut;
    private static ClientLevel level;
    private static ClientLevel unloaded;

    public static CombatPresentationClock.Sample clock() {
        return STATE.sample(refresh());
    }

    /** Query on every render. A phase received late starts at its verified elapsed tick. */
    public static Frame frame(Entity entity, Channel channel, String kind) {
        long now = refresh();
        var tracked = entity == null ? null : STATE.subjects.get(entity.getId());
        return STATE.frame(tracked != null && resolve(tracked) == entity ? tracked : null, channel, kind, now);
    }

    /** The latest accepted UX-03 representative action, without falling back to an older kind. */
    public static Frame representativeFrame(Entity entity) {
        long now = refresh();
        var tracked = entity == null ? null : STATE.subjects.get(entity.getId());
        return STATE.representativeFrame(tracked != null && resolve(tracked) == entity ? tracked : null, now);
    }

    /** Single drain point for a consumer that dispatches actual local input receipts. */
    public static List<Receipt<Availability>> drainLocalAvailability() {
        return STATE.drain(STATE.availability, refresh(), CombatPresentationClient::isLocal);
    }

    /** Drain verified contact results that do not have a dedicated client cue. */
    public static List<Receipt<Feedback>> drainFeedback() {
        return STATE.drain(STATE.feedback, refresh(), subject -> feedbackActor(subject) != null,
                result -> !BStepDodgeFeedback.accepts(result));
    }

    /** Score receipts are available only for the current local player. */
    public static List<Receipt<Score>> drainLocalScores() {
        return STATE.drain(STATE.scores, refresh(), CombatPresentationClient::isLocal);
    }

    /** Call when models, renderer resources, or a backend are replaced. Re-query phases for new leases. */
    public static void invalidateLayers() {
        STATE.invalidateLayers();
        pruneLayers(System.nanoTime());
    }

    /** One slot per physical layer. Keep the claim with the installed layer and release through that claim. */
    public static final class LayerSlot {
        private Claim active;

        public Optional<Claim> install(Lease lease, Runnable apply, Runnable remove) {
            Objects.requireNonNull(apply);
            Objects.requireNonNull(remove);
            if (!current(lease, refresh())) return Optional.empty();
            if (active != null && active.lease == lease) return Optional.of(active);
            if (active != null) active.release();
            if (!current(lease, System.nanoTime())) return Optional.empty();
            Claim claim = new Claim(lease, remove);
            active = claim;
            ATTACHED.add(this);
            try {
                apply.run();
            } catch (RuntimeException | Error failure) {
                claim.release();
                throw failure;
            }
            return Optional.of(claim);
        }

        public final class Claim {
            private final Lease lease;
            private final Runnable remove;

            private Claim(Lease lease, Runnable remove) {
                this.lease = lease;
                this.remove = remove;
            }

            public void release() {
                if (active != this) return;
                active = null;
                ATTACHED.remove(LayerSlot.this);
                remove.run();
            }
        }
    }

    @EventBusSubscriber(modid = VisualsMod.ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void client(FMLClientSetupEvent event) {
            event.enqueueWork(() -> {
                try {
                    Class.forName("dev.combatprototype.network.CombatPresentationPayload", false,
                            CombatPresentationClient.class.getClassLoader());
                } catch (ClassNotFoundException absent) {
                    return;
                }
                CoreWire.install();
            });
        }

        @SubscribeEvent
        public static void reload(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) resources -> invalidateLayers());
        }
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        long now = refresh();
        STATE.subjects.values().forEach(CombatPresentationClient::resolve);
        STATE.prune(now);
        if (!STATE.feedback.isEmpty()) {
            var dodges = STATE.drain(STATE.feedback, now, subject -> feedbackActor(subject) instanceof AbstractClientPlayer,
                    BStepDodgeFeedback::accepts);
            for (var receipt : dodges) {
                if (feedbackActor(receipt.subject()) instanceof AbstractClientPlayer actor) {
                    BStepDodgeFeedback.play(actor, receipt.event());
                }
            }
        }
    }

    @SubscribeEvent
    public static void beforeRender(RenderFrameEvent.Pre event) {
        if (!ATTACHED.isEmpty()) refresh();
    }

    @SubscribeEvent
    public static void entityLeft(EntityLeaveLevelEvent event) {
        if (event.getLevel() == level) removeEntity(event.getEntity());
    }

    @SubscribeEvent
    public static void playerCloned(ClientPlayerNetworkEvent.Clone event) {
        removeEntity(event.getOldPlayer());
    }

    @SubscribeEvent
    public static void levelUnloaded(LevelEvent.Unload event) {
        if (level == null || event.getLevel() != level) return;
        unloaded = level;
        level = null;
        STATE.changeLevel(true);
        pruneLayers(System.nanoTime());
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        loggedOut = Minecraft.getInstance().getConnection();
        unloaded = level;
        connection = null;
        level = null;
        STATE.changeLevel(false);
        pruneLayers(System.nanoTime());
    }

    private static long refresh() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientPacketListener actualConnection = minecraft.getConnection();
        ClientLevel actualLevel = minecraft.level;
        if (actualConnection != loggedOut) loggedOut = null;
        if (actualLevel != unloaded) unloaded = null;
        if (actualConnection == loggedOut) actualConnection = null;
        if (actualLevel == unloaded || actualConnection == null) actualLevel = null;
        if (connection != actualConnection || level != actualLevel) {
            STATE.changeLevel(connection == actualConnection);
            connection = actualConnection;
            level = actualLevel;
        }
        long now = System.nanoTime();
        STATE.advance(now);
        pruneLayers(now);
        return now;
    }

    private static void removeEntity(Entity entity) {
        var tracked = STATE.subjects.get(entity.getId());
        if (tracked == null || !tracked.subject.uuid().equals(entity.getUUID())
                || tracked.entity != null && tracked.entity != entity || tracked.removed) return;
        tracked.entity = entity;
        STATE.localRemoval(tracked);
        pruneLayers(System.nanoTime());
    }

    private static Entity resolve(CombatPresentationState.Tracked tracked) {
        if (tracked == null || level == null || tracked.removed) return null;
        Entity current = level.getEntity(tracked.subject.entityId());
        if (tracked.entity != null && (current != tracked.entity || !tracked.entity.isAlive())) {
            STATE.localRemoval(tracked);
            return null;
        }
        if (current == null || !current.isAlive() || !current.getUUID().equals(tracked.subject.uuid())) return null;
        tracked.entity = current;
        return current;
    }

    private static boolean isLocal(Subject subject) {
        var player = Minecraft.getInstance().player;
        return player != null && player.getId() == subject.entityId() && player.getUUID().equals(subject.uuid())
                && resolve(STATE.subjects.get(subject.entityId())) == player;
    }

    private static Entity feedbackActor(Subject subject) {
        var tracked = STATE.subjects.get(subject.entityId());
        return tracked != null && tracked.subject.equals(subject) ? resolve(tracked) : null;
    }

    private static boolean current(Lease lease, long now) {
        if (lease == null) return false;
        var tracked = STATE.subjects.get(lease.subject.entityId());
        return tracked != null && tracked.subject.equals(lease.subject) && resolve(tracked) != null
                && STATE.frame(tracked, lease.channel, lease.kind, now).lease() == lease;
    }

    private static void pruneLayers(long now) {
        if (ATTACHED.isEmpty()) return;
        for (LayerSlot slot : List.copyOf(ATTACHED)) {
            var claim = slot.active;
            if (claim != null && !current(claim.lease, now)) claim.release();
        }
    }

    private static final class CoreWire {
        static void install() {
            CombatPresentationPayload.clientReceiver = CoreWire::receive;
        }

        private static void receive(CombatPresentationPayload packet, Connection source) {
            var listener = Minecraft.getInstance().getConnection();
            if (listener == null || listener.getConnection() != source) return;
            long now = refresh();
            if (connection != listener || level == null || packet.serverTick() < 0 || packet.sequence() < 0
                    || !packet.dimension().equals(level.dimension().location()) || !STATE.session(packet.session())) return;
            long sequence = packet.sequence();
            long tick = packet.serverTick();
            switch (packet.event()) {
                case CombatPresentationPayload.Clock ignored -> STATE.pulse(sequence, tick, now);
                case CombatPresentationPayload.Retired retired -> {
                    var tracked = STATE.subject(subject(retired.subject()), sequence);
                    if (tracked != null) STATE.retire(tracked, sequence, tick, now);
                }
                case CombatPresentationPayload.Action action -> {
                    var tracked = tracked(action.subject(), sequence, tick, false);
                    if (tracked != null) STATE.phase(tracked, Channel.ACTION, new Phase(action.instanceId(),
                            action.actionId(), action.phase(), action.startTick(), action.endTickExclusive(),
                            action.active(), action.reason()), sequence, tick, now);
                }
                case CombatPresentationPayload.Defense defense -> {
                    var tracked = tracked(defense.subject(), sequence, tick, false);
                    if (tracked != null) STATE.phase(tracked, Channel.DEFENSE, new Phase(defense.instanceId(),
                            defense.kind(), "", defense.startTick(), defense.endTickExclusive(),
                            defense.active(), defense.reason()), sequence, tick, now);
                }
                case CombatPresentationPayload.Availability availability -> {
                    var tracked = tracked(availability.subject(), sequence, tick, true);
                    if (tracked != null) STATE.availability(tracked, new Availability(availability.actionId(),
                            availability.eligibility(), availability.reason(), availability.cooldownEndTick()),
                            sequence, tick, now);
                }
                case CombatPresentationPayload.Feedback feedback -> {
                    var tracked = tracked(feedback.subject(), sequence, tick, false);
                    if (tracked != null) STATE.feedback(tracked, new Feedback(feedback.instanceId(),
                            feedback.phaseId(), feedback.result(), feedback.targetEntityId()), sequence, tick, now);
                }
                case CombatPresentationPayload.Score score -> {
                    var tracked = tracked(score.subject(), sequence, tick, true);
                    if (tracked != null) STATE.score(tracked, new Score(score.scoreSequence(), score.cause(),
                            score.delta(), score.settlement(), score.reinforcementId()), sequence, tick, now);
                }
            }
        }

        private static Subject subject(CombatPresentationPayload.Subject subject) {
            return new Subject(subject.entityId(), subject.entityUuid(), subject.generation());
        }

        private static CombatPresentationState.Tracked tracked(CombatPresentationPayload.Subject wireSubject,
                                                              long sequence, long tick, boolean localOnly) {
            Subject subject = subject(wireSubject);
            Entity current = level.getEntity(subject.entityId());
            if (current != null && (!current.isAlive() || !current.getUUID().equals(subject.uuid()))) return null;
            if (localOnly && (current == null || current != Minecraft.getInstance().player)) return null;
            var tracked = STATE.subject(subject, sequence);
            if (tracked == null) return null;
            resolve(tracked);
            if (tracked.removed) {
                if (current == null || current == tracked.entity || tick < tracked.removedAt) return null;
                tracked.removed = false;
                tracked.entity = current;
            }
            return tracked;
        }
    }

    private CombatPresentationClient() {}
}
