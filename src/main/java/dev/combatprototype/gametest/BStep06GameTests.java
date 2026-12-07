package dev.combatprototype.gametest;

import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.attack.OrdinaryMelee;
import dev.combatprototype.defense.BStepManager;
import dev.combatprototype.defense.BStepResolvedEvent;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.network.CombatNetworking;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.rating.RatingProgression;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.threat.ThreatEvent;
import dev.combatprototype.threat.ThreatEvents;
import dev.combatprototype.threat.ThreatLedger;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.ChannelAttributes;
import net.neoforged.neoforge.network.registration.NetworkChannel;
import net.neoforged.neoforge.network.registration.NetworkPayloadSetup;

@GameTestHolder("combatprototype_23a")
@PrefixGameTestTemplate(false)
public final class BStep06GameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String BATCH = "combatprototype_bstep06";

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 70)
    public static void packetMovesOneBlockAndProtectsForTenTicks(GameTestHelper helper) {
        var test = new Fixture(helper);
        var player = test.player;
        test.check(() -> {
            ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
            test.after(11, () -> {
                test.assertRank(RatingRank.B);
                Vec3 origin = player.position();
                test.press(1, 0, 1);
                Vec3 destination = origin.add(1, 0, 0);
                helper.assertTrue(player.position().distanceToSqr(destination) < 1.0E-8, "B-step did not move exactly one block");
                helper.assertTrue(BStepManager.protectionRemaining(player) == 10
                        && BStepManager.cooldownRemaining(player) == 50, "Incorrect initial protection or cooldown");
                test.press(1, 0, 1);
                helper.assertTrue(player.position().distanceToSqr(destination) < 1.0E-8, "Replay moved the player again");
                test.after(1, () -> {
                    test.press(2, 0, 1);
                    helper.assertTrue(player.position().distanceToSqr(destination) < 1.0E-8
                            && BStepManager.cooldownRemaining(player) == 49, "Fresh early press bypassed or restarted cooldown");
                });
                test.after(9, () -> {
                    float health = player.getHealth();
                    helper.assertTrue(BStepManager.protectionRemaining(player) == 1
                            && !player.hurt(player.damageSources().magic(), 4)
                            && player.getHealth() == health, "Last protection tick did not veto damage");
                });
                test.after(10, () -> helper.assertTrue(BStepManager.protectionRemaining(player) == 0
                        && player.hurt(player.damageSources().magic(), 4), "Protection survived its exclusive end"));
                test.after(50, () -> {
                    test.assertRank(RatingRank.B);
                    helper.assertTrue(BStepManager.cooldownRemaining(player) == 0 && test.resolved.isEmpty()
                            && BStepManager.reinforcement(player) == 0, "Unverified defense granted a refund or token");
                    Vec3 before = player.position();
                    test.press(1, 0, 1);
                    test.press(2, 0, 1);
                    helper.assertTrue(player.position().distanceToSqr(before) < 1.0E-8
                            && BStepManager.cooldownRemaining(player) == 0, "Previously seen press replayed after cooldown");
                    BlockPos wall = BlockPos.containing(before.add(1, 0, 0));
                    var level = helper.getLevel();
                    var original = level.getBlockState(wall);
                    level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                    try {
                        test.press(3, 0, 1);
                        helper.assertTrue(ParryManager.timeline(player).lastToken() == 3
                                && player.getBoundingBox().maxX <= wall.getX() + 1.0E-6
                                && player.getX() < before.x + .99, "B-step crossed a solid block");
                    } finally {
                        level.setBlockAndUpdate(wall, original);
                    }
                    test.succeed();
                });
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 38)
    public static void nativeArrowRefundsOnceAndTheTokenSurvivesRankUp(GameTestHelper helper) {
        var test = new Fixture(helper);
        var player = test.player;
        test.check(() -> {
            helper.getLevel().addNewPlayer(player);
            var shooter = test.arena.mob(EntityType.SKELETON, -3, 0, 6);
            ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
            test.after(11, () -> {
                test.assertRank(RatingRank.B);
                var first = test.arrow(shooter);
                var second = test.arrow(shooter);
                var original = test.latest(first).key();
                test.after(1, () -> {
                    test.press(1, 1, 0);
                    helper.assertTrue(BStepManager.cooldownRemaining(player) == 50, "Step did not start at B");
                    var firstImpact = test.impact(first);
                    helper.assertTrue(firstImpact.key().attackId() == original.attackId()
                            && firstImpact.key().phaseId() != original.phaseId(), "Arrow impact lost its original attack identity");
                    test.after(1, () -> {
                        helper.assertTrue(test.resolved.size() == 1, "Native avoidance did not resolve exactly once");
                        var resolution = test.resolved.getFirst();
                        helper.assertTrue(resolution.stepToken() == 1 && resolution.key().equals(firstImpact.key())
                                && resolution.proof().outcome() == ThreatEvent.Outcome.B_STEP_IMMUNE,
                                "Refund receipt did not retain the step token and native threat phase");
                        helper.assertTrue(BStepManager.cooldownRemaining(player) == 24, "Refund did not set readiness to start + 25T");
                        long token = BStepManager.reinforcement(player);
                        helper.assertTrue(token > 0, "Avoidance did not grant reinforcement");
                        var secondImpact = test.impact(second);
                        test.after(1, () -> {
                            helper.assertTrue(test.ledger().event(secondImpact.key()).orElseThrow().consumedPlayers()
                                    .contains(player.getUUID()), "Second valid avoidance never reached end-of-tick settlement");
                            helper.assertTrue(test.resolved.size() == 1 && BStepManager.cooldownRemaining(player) == 23
                                    && BStepManager.reinforcement(player) == token, "One step refunded or minted a token more than once");
                            test.assertRank(RatingRank.B);
                            ServerRating.redeemDodge(player, PerfectCounterattack.nextActionId(), 170, false);
                            test.after(11, () -> test.reinforceSword(token));
                        });
                    });
                });
            });
        });
    }

    private static final class Fixture implements AutoCloseable {
        final GameTestHelper helper;
        final StageEightPunchGameTests.Fixture arena;
        final ServerPlayer player;
        final EmbeddedChannel channel;
        final ArrayList<Arrow> arrows = new ArrayList<>();
        final ArrayList<BStepResolvedEvent> resolved = new ArrayList<>();
        final Consumer<BStepResolvedEvent> listener;
        boolean closed;

        Fixture(GameTestHelper helper) {
            this.helper = helper;
            arena = new StageEightPunchGameTests.Fixture(helper);
            player = arena.player;
            var connection = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(connection);
            var id = ParryInputPayload.TYPE.id();
            ChannelAttributes.setConnectionType(connection, ConnectionType.NEOFORGE);
            ChannelAttributes.setPayloadSetup(connection, new NetworkPayloadSetup(Map.of(ConnectionProtocol.PLAY,
                    Map.of(id, new NetworkChannel(id, CombatNetworking.CORE_PROTOCOL)))));
            new ServerGamePacketListenerImpl(player.server, connection, player,
                    CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener callback) {}
            };
            listener = event -> { if (event.player() == player) resolved.add(event); };
            NeoForge.EVENT_BUS.addListener(listener);
        }

        void press(long token, float forward, float left) {
            var input = new ParryInputPayload(token, ParryInputPayload.PRESS, ParryManager.clock(player), 0, forward, left);
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess(), ConnectionType.NEOFORGE);
            try {
                ParryInputPayload.CODEC.encode(buffer, input);
                player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(ParryInputPayload.CODEC.decode(buffer)));
            } finally {
                buffer.release();
            }
        }

        ThreatLedger ledger() {
            return ThreatEvents.ledger(player.server);
        }

        Arrow arrow(LivingEntity shooter) {
            var arrow = new Arrow(EntityType.ARROW, helper.getLevel());
            arrows.add(arrow);
            arrow.setOwner(shooter);
            arrow.setNoGravity(true);
            arrow.setBaseDamage(2);
            arrow.setPos(player.position().add(0, 1, 5));
            arrow.setDeltaMovement(0, 0, -2);
            arrow.tick();
            return arrow;
        }

        ThreatEvent latest(Arrow arrow) {
            return ledger().events().stream().filter(phase -> phase.source().directEntity().equals(arrow.getUUID()))
                    .reduce((previous, next) -> next).orElseThrow();
        }

        ThreatEvent impact(Arrow arrow) {
            float health = player.getHealth();
            arrow.setDeltaMovement(0, 0, -5);
            arrow.tick();
            var phase = latest(arrow);
            var observation = phase.observations().get(player.getUUID());
            helper.assertTrue(observation != null && observation.outcome() == ThreatEvent.Outcome.B_STEP_IMMUNE
                    && player.getHealth() == health, "Native arrow did not reach the B-step damage veto");
            return phase;
        }

        void reinforceSword(long token) {
            assertRank(RatingRank.A);
            helper.assertTrue(BStepManager.reinforcement(player) == token, "Rank transition cleared the token");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            var target = arena.mob(EntityType.COW, 0, 0, 2);
            target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
            double before = ServerRating.score(player);
            var transaction = ServerRating.tryCommit(player, PerfectCounterattack.nextActionId(),
                    RatingRank.Permission.SMALL_DERIVATION, 0, true);
            helper.assertTrue(transaction != null, "Could not open the advanced rating transaction at A");
            var baseline = swing(target);
            helper.assertTrue(baseline.reinforcementId() == 0 && BStepManager.reinforcement(player) == token,
                    "Advanced transaction redeemed reinforcement");
            near(ServerRating.score(player), before, "Advanced ordinary route awarded rating");
            helper.assertTrue(ServerRating.settle(player, transaction, RatingProgression.Settlement.NO_CONSUMPTION),
                    "Advanced transaction did not close");
            after(1, () -> redeemSword(token, target, baseline.effectiveHealthLoss(), before));
        }

        void redeemSword(long token, LivingEntity target, float baselineDamage, double before) {
            var first = swing(target);
            helper.assertTrue(first.reinforcementId() == token && BStepManager.reinforcement(player) == 0,
                    "First ordinary sword hit did not consume the original token");
            near(first.effectiveHealthLoss(), baselineDamage + 3, "First sword damage");
            near(ServerRating.score(player) - before, 80, "First sword rating (30 + 50)");
            var second = swing(target);
            helper.assertTrue(second.reinforcementId() == 0, "Second ordinary sword hit redeemed the spent token");
            near(second.effectiveHealthLoss(), baselineDamage, "Second sword damage");
            near(ServerRating.score(player) - before, 110, "Total rating after two legal sword hits");
            succeed();
        }

        OrdinaryDamage.Receipt swing(LivingEntity target) {
            for (int tick = 0; tick < 25; tick++) player.doTick();
            player.setPos(arena.at);
            player.setDeltaMovement(Vec3.ZERO);
            player.setOnGround(true);
            player.fallDistance = 0;
            target.setPos(arena.at.add(0, 0, 2));
            target.setDeltaMovement(Vec3.ZERO);
            target.setHealth(target.getMaxHealth());
            target.invulnerableTime = 0;
            var receipts = new ArrayList<OrdinaryDamage.Receipt>();
            helper.assertTrue(OrdinaryMelee.resolve(player, receipts::add) == OrdinaryMelee.Contact.CONTACT
                    && receipts.size() == 1 && receipts.getFirst().effective(), "Native sword path lacked an effective hit receipt");
            return receipts.getFirst();
        }

        void near(double actual, double expected, String label) {
            StageEightPunchGameTests.near(helper, actual, expected, label);
        }

        void assertRank(RatingRank rank) {
            helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == rank, "Expected settled rank " + rank);
        }

        void after(int ticks, Runnable action) {
            helper.runAfterDelay(ticks, () -> check(action));
        }

        void check(Runnable action) {
            if (closed) return;
            try {
                action.run();
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        void succeed() {
            close();
            helper.succeed();
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            NeoForge.EVENT_BUS.unregister(listener);
            try {
                arrows.forEach(Arrow::discard);
                arena.close();
            } finally {
                channel.finishAndReleaseAll();
            }
        }
    }

    private BStep06GameTests() {}
}
