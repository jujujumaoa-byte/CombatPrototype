package dev.combatprototype.gametest;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.TimeStopManager;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;

@GameTestHolder(Ticket17CoreGameTests.NAMESPACE)
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = CombatMod.ID)
public final class Ticket17CoreGameTests {
    static final String NAMESPACE = "combatprototype_17_core";
    private static final String ARENA = "stage_two_arena";
    private static final String OVERLAP = "ticket_17_core_overlap";
    private static final String LIFECYCLE = "ticket_17_core_lifecycle";
    private static final int STAGGER = 12;
    private static final int RATE_START = 4;
    private static final int RATE_END = 22;
    private static final int OVERLAP_TIMEOUT = 240;
    private static final int PAIRS = 16;
    private static final int REPLACED_PAIRS = 4;
    private static final float LOW_RATE = 5.0F;
    private static final Logger LOGGER = LogUtils.getLogger();
    private static Sample activeSample;

    @SubscribeEvent
    public static void loadTemplate(ServerAboutToStartEvent event) {
        if (!(event.getServer() instanceof GameTestServer)
                || !Arrays.asList(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).contains(NAMESPACE)) return;
        var templates = event.getServer().getStructureManager();
        var original = templates.get(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, ARENA)).orElseThrow();
        templates.getOrCreate(ResourceLocation.fromNamespaceAndPath(NAMESPACE, ARENA))
                .load(BuiltInRegistries.BLOCK.asLookup(), original.save(new CompoundTag()));
    }

    @GameTest(template = ARENA, batch = OVERLAP, timeoutTicks = OVERLAP_TIMEOUT)
    public static void staggeredOwnersExpireOnServerTicks(GameTestHelper helper) {
        withSample(helper, sample -> {
            int duration = CombatConfig.TIME_STOP_TICKS.get();
            helper.assertTrue(duration > RATE_END && duration + STAGGER + 2 < OVERLAP_TIMEOUT,
                    "Overlap sample needs 23..225 configured duration ticks, got " + duration);
            double radius = CombatConfig.TIME_STOP_RADIUS.get();
            Vec3 lower = sample.origin;
            Vec3 upper = lower.add(0, radius + 2, 0);
            Vec3 middle = lower.lerp(upper, 0.5);
            helper.assertTrue(upper.y + 2 < sample.level.getMaxBuildHeight(), "Upper owner is above the sample build height");
            var first = sample.player("Ticket17OwnerA", lower);
            var second = sample.player("Ticket17OwnerB", upper);
            var observer = sample.player("Ticket17Observer", middle.add(0, 0, 2));
            var shared = List.of(Probe.capture(observer), sample.cow(middle.add(-2, 0, 2)), sample.arrow(middle.add(0, 2, 0)));
            var firstStop = sample.start(first);
            UUID firstId = firstStop.sourceId();
            long started = ParryManager.clock(first);
            int serverStarted = first.server.getTickCount();
            sample.assertHeld(shared, Set.of(firstId), "first owner only");
            sample.assertSources(second, Set.of(), "second owner starts outside the first sphere");

            sample.after(RATE_START, () -> {
                long clock = ParryManager.clock(first);
                int remaining = firstStop.remainingTicks();
                sample.setLowRate();
                helper.assertTrue(ParryManager.clock(first) == clock && firstStop.remainingTicks() == remaining,
                        "Changing target tick rate advanced or rescaled an active lifetime within the same server tick");
            });
            sample.after(STAGGER, () -> {
                var secondStop = sample.start(second);
                UUID secondId = secondStop.sourceId();
                helper.assertTrue(!firstId.equals(secondId), "Distinct owners received the same freeze source");
                first.setPos(middle.add(-2, 0, -2));
                second.setPos(middle.add(2, 0, -2));
                helper.assertTrue(first.position().distanceToSqr(upper) < radius * radius
                                && second.position().distanceToSqr(lower) < radius * radius,
                        "Both owners must enter the other fixed sphere to test mutual exemption");

                sample.after(RATE_END - STAGGER, () -> {
                    sample.assertHeld(shared, Set.of(firstId, secondId), "both owners active at low target rate");
                    sample.assertSources(first, Set.of(), "first active owner in both spheres");
                    sample.assertSources(second, Set.of(), "second active owner in both spheres");
                    helper.assertTrue(first.server.tickRateManager().tickrate() == LOW_RATE
                                    && first.server.getTickCount() - serverStarted == RATE_END
                                    && ParryManager.clock(first) - started == RATE_END
                                    && firstStop.remainingTicks() == duration - RATE_END
                                    && secondStop.remainingTicks() == duration - (RATE_END - STAGGER),
                            "Staggered lifetimes must consume one tick per actual server tick at the 5 TPS target");
                    long wallMs = (System.nanoTime() - sample.lowRateStartNanos) / 1_000_000;
                    sample.restoreRate();
                    helper.assertTrue(firstStop.remainingTicks() == duration - RATE_END
                                    && secondStop.remainingTicks() == duration - (RATE_END - STAGGER),
                            "Restoring target tick rate rescaled an active lifetime");
                    LOGGER.info("[Ticket17Core] overlap clock: 3 mock players, 1 cow, 1 arrow; {} game ticks at target {} TPS, wall={}ms (unpaced GameTestServer), configured duration={}t, radius={}",
                            RATE_END - RATE_START, LOW_RATE, wallMs, duration, radius);
                });
                sample.after(duration - STAGGER - 1, () ->
                        sample.assertHeld(shared, Set.of(firstId, secondId), "one tick before first deadline"));
                sample.after(duration - STAGGER + 1, () -> {
                    helper.assertTrue(!TimeStopManager.hasOwnedSession(first) && TimeStopManager.hasOwnedSession(second),
                            "First deadline did not retire only its own session");
                    sample.assertHeld(shared, Set.of(secondId), "one tick after first deadline");
                    sample.assertSources(first, Set.of(secondId), "former owner no longer has active-owner exemption");
                    sample.assertSources(second, Set.of(), "remaining owner stays exempt");
                });
                sample.after(duration - 1, () ->
                        sample.assertHeld(shared, Set.of(secondId), "one tick before last deadline"));
                sample.after(duration + 2, () -> {
                    helper.assertTrue(!TimeStopManager.hasOwnedSession(first) && !TimeStopManager.hasOwnedSession(second),
                            "A session survived the last deadline");
                    sample.assertSources(first, Set.of(), "first owner after last deadline");
                    sample.assertSources(second, Set.of(), "second owner after last deadline");
                    sample.assertResumed(shared);
                    sample.finish();
                });
            });
        });
    }

    @GameTest(template = ARENA, batch = LIFECYCLE, timeoutTicks = 28)
    public static void boundedEntityChurnThawsAfterOwnerRemoval(GameTestHelper helper) {
        withSample(helper, sample -> {
            helper.assertTrue(CombatConfig.TIME_STOP_TICKS.get() > 13, "Lifecycle sample needs at least 14 configured duration ticks");
            var owner = sample.player("Ticket17Churn", sample.origin.add(0, -3, 0));
            var live = new ArrayList<Probe>();
            for (int pair = 0; pair < PAIRS; pair++) sample.spawnPair(live, pair);
            Set<UUID> held = Set.of(sample.start(owner).sourceId());
            long started = sample.level.getGameTime();
            long startNanos = System.nanoTime();
            sample.assertHeld(live, held, "initial population");

            sample.after(6, () -> {
                sample.assertHeld(live, held, "before remove/replace");
                for (int index = 0; index < REPLACED_PAIRS * 2; index++) {
                    Entity removed = live.removeFirst().entity();
                    removed.discard();
                    helper.assertTrue(sample.level.getEntity(removed.getUUID()) == null,
                            "Discarded entity remains registered: " + removed.getUUID());
                }
                for (int pair = 0; pair < REPLACED_PAIRS; pair++) sample.spawnPair(live, pair);
            });
            sample.after(7, () -> {
                helper.assertTrue(live.size() == PAIRS * 2, "Unexpected live sample size after replacement");
                sample.assertHeld(live, held, "replacement population held before its first simulation step");
            });
            sample.after(13, () -> {
                sample.assertHeld(live, held, "before removing an active owner");
                helper.assertTrue(TimeStopManager.hasOwnedSession(owner), "Owner session expired before lifecycle stimulus");
                owner.discard();
            });
            sample.after(15, () -> {
                helper.assertTrue(!TimeStopManager.hasOwnedSession(owner) && sample.level.getEntity(owner.getUUID()) == null,
                        "Removed owner or its session remains registered");
                sample.assertResumed(live);
                LOGGER.info("[Ticket17Core] lifecycle: 1 mock owner, peak {} cows + {} arrows, {} replacements of each, {} game ticks, wall={}ms (unpaced GameTestServer)",
                        PAIRS, PAIRS, REPLACED_PAIRS, sample.level.getGameTime() - started, (System.nanoTime() - startNanos) / 1_000_000);
                sample.finish();
            });
        });
    }

    @AfterBatch(batch = OVERLAP)
    public static void cleanOverlap(ServerLevel level) { cleanSample(level); }

    @AfterBatch(batch = LIFECYCLE)
    public static void cleanLifecycle(ServerLevel level) { cleanSample(level); }

    private static void cleanSample(ServerLevel level) {
        if (activeSample != null && activeSample.level == level) activeSample.close();
    }

    private static void withSample(GameTestHelper helper, Consumer<Sample> setup) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer && activeSample == null,
                "Ticket 17 Core needs an isolated GameTestServer run");
        var sample = new Sample(helper);
        activeSample = sample;
        sample.run(() -> setup.accept(sample));
    }

    private record Probe(Entity entity, Vec3 position, int age) {
        static Probe capture(Entity entity) { return new Probe(entity, entity.position(), entity.tickCount); }
    }

    private static final class Sample {
        final GameTestHelper helper;
        final ServerLevel level;
        final Vec3 origin;
        final List<Entity> spawned = new ArrayList<>();
        final List<ParryEffects.RunningEffect> stops = new ArrayList<>();
        Float savedRate;
        long lowRateStartNanos;

        Sample(GameTestHelper helper) {
            this.helper = helper;
            level = helper.getLevel();
            var bounds = helper.getBounds();
            origin = new Vec3(bounds.getCenter().x, bounds.maxY + 8, bounds.getCenter().z);
        }

        ServerPlayer player(String name, Vec3 position) {
            var profile = new GameProfile(UUID.randomUUID(), name);
            var player = new ServerPlayer(level.getServer(), level, profile, ClientInformation.createDefault());
            spawned.add(player);
            new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player,
                    CommonListenerCookie.createInitial(profile, false)) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener listener) {}
            };
            player.moveTo(position.x, position.y, position.z, 0, 0);
            player.setGameMode(GameType.SURVIVAL);
            player.setNoGravity(true);
            level.addNewPlayer(player);
            assertPresent(player, "spawned mock player");
            return player;
        }

        Probe cow(Vec3 position) {
            var cow = new Cow(EntityType.COW, level);
            cow.setNoAi(true);
            return spawn(cow, position);
        }

        Probe arrow(Vec3 position) {
            var arrow = new Arrow(EntityType.ARROW, level);
            arrow.setDeltaMovement(0.25, 0, 0);
            return spawn(arrow, position);
        }

        Probe spawn(Entity entity, Vec3 position) {
            spawned.add(entity);
            entity.setPos(position);
            entity.setNoGravity(true);
            helper.assertTrue(level.addFreshEntity(entity), "World refused to spawn " + entity.getType());
            return Probe.capture(entity);
        }

        void spawnPair(List<Probe> live, int pair) {
            Vec3 position = origin.add((pair % 4 - 1.5) * 1.5, 0, (pair / 4 - 1.5) * 1.5);
            live.add(cow(position));
            live.add(arrow(position.add(0, 2, 0)));
        }

        ParryEffects.RunningEffect start(ServerPlayer player) {
            var stop = TimeStopManager.start(player);
            helper.assertTrue(stop != null, "Core time-stop manager refused " + player.getScoreboardName());
            stops.add(stop);
            helper.assertTrue(TimeStopManager.hasOwnedSession(player), "Start did not register an active session");
            return stop;
        }

        void assertPresent(Entity entity, String stage) {
            helper.assertTrue(entity.isAlive() && level.getEntity(entity.getUUID()) == entity,
                    stage + ": entity missing from level: " + entity.getType() + " " + entity.getUUID());
        }

        void assertSources(Entity entity, Set<UUID> expected, String stage) {
            Set<UUID> actual = EntityFreezeManager.sources(entity);
            helper.assertTrue(actual.equals(expected), stage + ": " + entity.getType() + " " + entity.getUUID()
                    + " sources expected " + expected + ", got " + actual);
        }

        void assertHeld(List<Probe> entities, Set<UUID> sources, String stage) {
            for (var probe : entities) {
                var entity = probe.entity();
                assertPresent(entity, stage);
                assertSources(entity, sources, stage);
                helper.assertTrue(entity.tickCount == probe.age() && entity.position().distanceToSqr(probe.position()) < 1.0E-8,
                        stage + ": frozen entity advanced age or position: " + entity.getType() + " " + entity.getUUID());
            }
        }

        void assertResumed(List<Probe> entities) {
            for (var probe : entities) {
                var entity = probe.entity();
                assertPresent(entity, "after thaw");
                assertSources(entity, Set.of(), "after thaw");
                helper.assertTrue(entity.tickCount > probe.age(), "Entity did not resume ticking: " + entity.getType() + " " + entity.getUUID());
                if (entity instanceof Arrow) helper.assertTrue(entity.getX() > probe.position().x + 0.1,
                        "Thawed arrow did not resume forward flight: " + entity.getUUID());
            }
        }

        void setLowRate() {
            var rate = level.getServer().tickRateManager();
            savedRate = rate.tickrate();
            lowRateStartNanos = System.nanoTime();
            rate.setTickRate(LOW_RATE);
        }

        void restoreRate() {
            if (savedRate == null) return;
            level.getServer().tickRateManager().setTickRate(savedRate);
            savedRate = null;
        }

        void after(int ticks, Runnable action) { helper.runAfterDelay(ticks, () -> run(action)); }

        void run(Runnable action) {
            if (activeSample != this) return;
            try { action.run(); }
            catch (RuntimeException | Error failure) {
                try { close(); }
                catch (RuntimeException | Error cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }

        void finish() {
            close();
            helper.succeed();
        }

        void close() {
            if (activeSample != this) return;
            activeSample = null;
            try { restoreRate(); }
            finally {
                try { stops.forEach(ParryEffects.RunningEffect::stop); }
                finally { spawned.forEach(Entity::discard); }
            }
        }
    }

    private Ticket17CoreGameTests() {}
}
