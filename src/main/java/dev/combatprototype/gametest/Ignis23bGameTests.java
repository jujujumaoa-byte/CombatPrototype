package dev.combatprototype.gametest;

import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.threat.IgnisThreats;
import dev.combatprototype.threat.ThreatEvent;
import dev.combatprototype.threat.ThreatEvents;
import dev.combatprototype.threat.VanillaThreats;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.slf4j.Logger;

import static dev.combatprototype.threat.ThreatEvent.*;

@GameTestHolder(Ignis23bGameTests.NAMESPACE)
@EventBusSubscriber(modid = CombatMod.ID)
public final class Ignis23bGameTests {
    static final String NAMESPACE = "combatprototype_23b_ignis";
    private static final ResourceLocation TEMPLATE = ResourceLocation.fromNamespaceAndPath(NAMESPACE, "stage_two_arena");
    private static final Logger LOGGER = LogUtils.getLogger();

    private enum Sample {
        HIT("HORIZONTAL_SWING_ATTACK", 31, Outcome.HIT, Obstruction.CLEAR),
        SOUL_HIT("HORIZONTAL_SWING_ATTACK_SOUL", 27, Outcome.HIT, Obstruction.CLEAR),
        WALK("HORIZONTAL_SWING_ATTACK", 31, Outcome.GEOMETRIC_AVOIDANCE, Obstruction.CLEAR),
        OUTSIDE("HORIZONTAL_SWING_ATTACK", 31, Outcome.MISS, Obstruction.CLEAR),
        WALL_WALK("HORIZONTAL_SWING_ATTACK", 31, Outcome.BLOCKED, Obstruction.BLOCK),
        WALL_HIT("HORIZONTAL_SWING_ATTACK", 31, Outcome.HIT, Obstruction.BLOCK),
        INTERRUPTED("HORIZONTAL_SWING_ATTACK", 31, null, null),
        FROZEN("HORIZONTAL_SWING_ATTACK", 31, null, null),
        UNSUPPORTED("HORIZONTAL_SMALL_SWING_ATTACK", 19, null, null),
        ROLLBACK("HORIZONTAL_SWING_ATTACK", 31, null, null);

        final String clip;
        final int frame;
        final Outcome outcome;
        final Obstruction obstruction;

        Sample(String clip, int frame, Outcome outcome, Obstruction obstruction) {
            this.clip = clip;
            this.frame = frame;
            this.outcome = outcome;
            this.obstruction = obstruction;
        }

        boolean walks() { return this == WALK || this == WALL_WALK; }
    }

    private static boolean enabled() {
        return !Boolean.getBoolean(IgnisThreats.DISABLE_PROPERTY)
                && Arrays.asList(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).contains(NAMESPACE)
                && ModList.get().getModContainerById("cataclysm")
                        .filter(mod -> mod.getModInfo().getVersion().toString().equals(IgnisThreats.CATACLYSM_VERSION)).isPresent();
    }

    @GameTestGenerator
    public static List<TestFunction> tests() {
        if (!enabled()) return List.of();
        return Arrays.stream(Sample.values()).map(sample -> new TestFunction(
                sample == Sample.ROLLBACK ? NAMESPACE + "_rollback" : NAMESPACE,
                "ignis23bgametests." + sample.name().toLowerCase(Locale.ROOT), TEMPLATE.toString(), 75, 0, true,
                helper -> start(helper, sample))).toList();
    }

    @SubscribeEvent
    public static void loadTemplate(ServerAboutToStartEvent event) {
        if (!(event.getServer() instanceof GameTestServer) || !enabled()) return;
        var templates = event.getServer().getStructureManager();
        var arena = templates.get(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "stage_two_arena")).orElseThrow();
        templates.getOrCreate(TEMPLATE).load(BuiltInRegistries.BLOCK.asLookup(), arena.save(new CompoundTag()));
    }

    private static void start(GameTestHelper helper, Sample sample) {
        var test = new Scenario(helper, sample);
        try {
            test.start();
            helper.onEachTick(() -> {
                try {
                    if (test.tick()) {
                        test.close();
                        helper.succeed();
                    }
                } catch (RuntimeException | Error failure) {
                    test.close();
                    throw failure;
                }
            });
        } catch (RuntimeException | Error failure) {
            test.close();
            throw failure;
        }
    }

    private static final class Scenario implements AutoCloseable {
        private final GameTestHelper helper;
        private final Sample sample;
        private final StageEightPunchGameTests.Fixture arena;
        private final ServerPlayer player;
        private final EmbeddedChannel channel;
        private Mob boss;
        private Method animationTick;
        private Method bossPhase;
        private boolean positioned;
        private boolean actionTaken;
        private Vec3 outward;
        private float health;
        private long actionTick;
        private ThreatEvent committed;
        private double freezeScore;
        private int thawFrame = -1;
        private boolean restoreAdapter;

        Scenario(GameTestHelper helper, Sample sample) {
            this.helper = helper;
            this.sample = sample;
            arena = new StageEightPunchGameTests.Fixture(helper);
            player = arena.player;
            var connection = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(connection);
            new ServerGamePacketListenerImpl(player.server, connection, player,
                    CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener listener) {}
            };
        }

        void start() {
            var registryId = ResourceLocation.fromNamespaceAndPath("cataclysm", "ignis");
            var type = BuiltInRegistries.ENTITY_TYPE.getOptional(registryId).orElseThrow();
            boss = (Mob) type.create(helper.getLevel());
            helper.assertTrue(boss != null && boss.getClass().getName().equals(IgnisThreats.ENTITY_CLASS),
                    "The registered entity is not the native Ignis class");
            var initialPlayer = arena.at.add(0, 0, 3.5);
            player.setPos(initialPlayer);
            player.setOnGround(true);
            player.connection.resetPosition();
            var spawn = initialPlayer.add(0, 0, 6);
            boss.moveTo(spawn.x, spawn.y, spawn.z, 180, 0);
            boss.setYBodyRot(180);
            boss.setYHeadRot(180);
            boss.setOnGround(true);
            boss.setPersistenceRequired();
            helper.getLevel().addNewPlayer(player);
            helper.assertTrue(helper.getLevel().addFreshEntity(boss), "Failed to register Ignis in the world");
            boss.setTarget(player);
            if (sample == Sample.ROLLBACK) {
                var ledger = ThreatEvents.ledger(player.server);
                restoreAdapter = ledger.isAdapterEnabled(IgnisThreats.ADAPTER);
                ledger.setAdapterEnabled(IgnisThreats.ADAPTER, false, ThreatEvents.now(player.server));
            }
            try {
                animationTick = boss.getClass().getMethod("getAnimationTick");
                bossPhase = boss.getClass().getMethod("getBossPhase");
                if (sample == Sample.SOUL_HIT) boss.getClass().getMethod("setBossPhase", int.class).invoke(boss, 1);
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException("Could not initialize the native Ignis animation probe", error);
            }
            setAnimation(sample.clip);
        }

        boolean tick() {
            int frame = readNativeInt(animationTick);
            if (sample == Sample.SOUL_HIT) helper.assertTrue(readNativeInt(bossPhase) == 1, "Soul sweep left native boss phase 1");
            var current = phase();
            helper.assertTrue(helper.getTick() < 65,
                    "Ignis sample timed out. Frame " + frame + ", target " + boss.getTarget() + ", phase " + current);
            if (!positioned && frame == sample.frame - 3) {
                double yaw = Math.toRadians(boss.yBodyRot);
                outward = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
                Vec3 start = boss.position().add(outward.scale(sample == Sample.OUTSIDE ? 6 : 4.72));
                player.setPos(start.x, arena.at.y, start.z);
                player.setOnGround(true);
                player.setDeltaMovement(Vec3.ZERO);
                player.connection.resetPosition();
                VanillaThreats.forgetWalk(player);
                health = player.getHealth();
                positioned = true;
            }
            if (!actionTaken && positioned && frame == sample.frame) {
                committed = current;
                if (sample != Sample.UNSUPPORTED && sample != Sample.ROLLBACK) {
                    helper.assertTrue(committed != null && committed.stage() == Stage.COMMITTED,
                            "Missing original commitment at the native impact frame " + frame);
                    helper.assertTrue(committed.committedGeometry().intersects(player.getBoundingBox()) == (sample != Sample.OUTSIDE),
                            "Probe was not on the expected side of the committed sweep");
                }
                if (sample == Sample.WALL_WALK || sample == Sample.WALL_HIT) putWall();
                if (sample.walks()) walk();
                if (sample == Sample.INTERRUPTED) setAnimation("HORIZONTAL_SMALL_SWING_ATTACK");
                actionTick = ThreatEvents.now(player.server);
                if (sample == Sample.OUTSIDE) {
                    helper.assertTrue(player.getUUID().equals(committed.target()) && actionTick < committed.decisionTick()
                                    && committed.targetRelationship() == Relationship.UNKNOWN
                                    && !ThreatEvents.ledger(player.server).credibleFor(player.getUUID(), player.level().dimension(), actionTick),
                            "An always-outside commitment was counted as a credible threat");
                }
                if (sample == Sample.FROZEN) {
                    helper.assertTrue(player.getUUID().equals(committed.target()) && actionTick < committed.decisionTick()
                                    && committed.targetRelationship() == Relationship.HOSTILE,
                            "Freeze must start on the player's committed warning before its decision");
                    freezeScore = ServerRating.score(player);
                    helper.assertTrue(EntityFreezeManager.addSource(boss, player.getUUID()), "Could not freeze native Ignis");
                }
                actionTaken = true;
            }
            long now = ThreatEvents.now(player.server);
            if (!actionTaken || now <= actionTick) return false;
            if (sample == Sample.FROZEN) return checkFrozenSweep(frame, current, now);
            if (sample == Sample.ROLLBACK) {
                trace(frame, current);
                float nativeAmount = (float) (boss.getAttributeValue(Attributes.ATTACK_DAMAGE) + player.getMaxHealth() * .06F);
                helper.assertTrue(frame == sample.frame + 1 && current == null && nativeHit()
                                && Math.abs(health - player.getHealth() - nativeAmount) < 1.0E-4,
                        "Disabling the adapter changed the native swing frame or damage, or opened a threat");
                return true;
            }
            if (sample == Sample.UNSUPPORTED || sample == Sample.INTERRUPTED) {
                trace(frame, current);
                helper.assertTrue(sample == Sample.UNSUPPORTED ? current == null && nativeHit()
                                : current != null && current.stage() == Stage.EXPIRED
                                && current.observations().isEmpty() && player.getHealth() == health,
                        "Unsupported or interrupted frame produced an unexpected observation");
                return true;
            }
            if (current == null || current.stage() != Stage.RESOLVED || ThreatEvents.now(player.server) <= current.decisionTick())
                return false;
            trace(frame, current);
            Observation observation = current.observations().get(player.getUUID());
            helper.assertTrue(current.key().equals(committed.key()) && current.decisionTick() - current.commitmentTick() == 3
                            && observation != null && observation.outcome() == sample.outcome
                            && observation.obstruction() == sample.obstruction,
                    "Unexpected native sweep result " + current);
            helper.assertTrue(sample.outcome == Outcome.HIT ? nativeHit() : player.getHealth() == health,
                    "Native health result disagrees with the sample");
            helper.assertTrue(current.consumedPlayers().contains(player.getUUID()) == (sample == Sample.WALK),
                    "The 23a consumer did not distinguish the accepted walk from the negative samples");
            return true;
        }

        private boolean checkFrozenSweep(int frame, ThreatEvent current, long now) {
            helper.assertTrue(current != null && current.key().equals(committed.key())
                            && current.decisionTick() == committed.decisionTick()
                            && (current.stage() == Stage.COMMITTED || current.stage() == Stage.EXPIRED)
                            && current.observations().isEmpty() && current.consumedPlayers().isEmpty(),
                    "Freeze or thaw replaced or settled the original warning: " + current);
            helper.assertTrue(ServerRating.score(player) == freezeScore, "The frozen warning changed the player's rating score");
            long expirationDeadline = committed.decisionTick() + 1;
            if (now > expirationDeadline) {
                helper.assertTrue(current.stage() == Stage.EXPIRED && current.updatedTick() <= expirationDeadline,
                        "The frozen warning missed its expiration deadline: " + current);
            }
            if (thawFrame >= 0) {
                if (frame < Math.max(thawFrame, sample.frame) + 2) return false;
                trace(frame, current);
                return true;
            }
            helper.assertTrue(EntityFreezeManager.isFrozen(boss) && player.getHealth() == health,
                    "The native sweep damaged the player or Ignis thawed before the deadline");
            if (now <= expirationDeadline) return false;
            helper.assertTrue(EntityFreezeManager.removeSource(boss, player.getUUID()) && !EntityFreezeManager.isFrozen(boss),
                    "Could not thaw native Ignis");
            thawFrame = frame;
            return false;
        }

        private ThreatEvent phase() {
            return ThreatEvents.ledger(player.server).events().stream()
                    .filter(event -> event.source().adapter().equals(IgnisThreats.ADAPTER)
                            && boss.getUUID().equals(event.source().attacker()))
                    .reduce((first, last) -> last).orElse(null);
        }

        private boolean nativeHit() {
            var source = player.getLastDamageSource();
            return player.getHealth() < health && source != null && source.getDirectEntity() == boss;
        }

        private void setAnimation(String name) {
            try {
                var field = boss.getClass().getField(name);
                boss.getClass().getMethod("setAnimation", field.getType()).invoke(boss, field.get(null));
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException("Could not start native Ignis animation " + name, error);
            }
        }

        private int readNativeInt(Method method) {
            try {
                return (int) method.invoke(boss);
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException("Could not read native Ignis " + method.getName(), error);
            }
        }

        private void walk() {
            Vec3 start = player.position();
            Vec3 end = start.add(outward.scale(1.1));
            player.connection.resetPosition();
            player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Pos(end.x, end.y, end.z, true));
            helper.assertTrue(player.position().distanceToSqr(end) < 1.0E-8,
                    "Vanilla rejected the walking packet. Start " + start + ", expected " + end + ", actual " + player.position());
        }

        private void putWall() {
            BlockPos base = BlockPos.containing(boss.position().lerp(player.position(), .68));
            for (int y = 0; y < 4; y++) {
                helper.getLevel().setBlockAndUpdate(base.above(y), Blocks.STONE.defaultBlockState());
            }
        }

        private void trace(int frame, ThreatEvent event) {
            LOGGER.info("IGNIS23B sample={} animation={} boss_phase={} impact_frame={} read_frame={} world_tick={} health={}->{} boss={} player={} phase={}",
                    sample, sample.clip, readNativeInt(bossPhase), sample.frame, frame, ThreatEvents.now(player.server), health, player.getHealth(),
                    boss.position(), player.position(), event);
        }

        @Override
        public void close() {
            if (boss != null) {
                if (sample == Sample.FROZEN) EntityFreezeManager.removeSource(boss, player.getUUID());
                boss.discard();
            }
            if (restoreAdapter) {
                ThreatEvents.ledger(player.server).setAdapterEnabled(IgnisThreats.ADAPTER, true, ThreatEvents.now(player.server));
            }
            arena.close();
            channel.finishAndReleaseAll();
        }
    }

    private Ignis23bGameTests() {}
}
