package dev.combatprototype.gametest;

import com.mojang.logging.LogUtils;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.playerrage.PlayerRage;
import dev.combatprototype.playerrage.PlayerRageLedger.AttackKind;
import dev.combatprototype.rating.ServerRating;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("combatprototype_14")
@PrefixGameTestTemplate(false)
public final class Ticket14RageGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String TEMPLATE_NAMESPACE = "combatprototype_23a";
    private static final String BATCH = "ticket_14_rage";

    private record Hardship(String name, int health, int secondHealthLoss, int misses, double beforeMisses,
                            boolean d1, boolean d2, boolean d3) {}

    @GameTestGenerator
    public static List<TestFunction> hardshipReplays() {
        return List.of(
                new Hardship("d1_at_15", 15, 0, 1, 197.4, true, false, false),
                new Hardship("d2_at_full_health", 100, 0, 4, 156.15, false, true, false),
                new Hardship("d3_after_healing_to_50", 50, 60, 3, 166.4625, false, false, true),
                new Hardship("no_hardship_after_healing_to_51", 51, 60, 3, 166.4625, false, false, false)
        ).stream().map(caseData -> new TestFunction(BATCH, "ticket14ragegametests." + caseData.name(),
                TEMPLATE_NAMESPACE + ":" + ARENA, 15, 0, true, helper -> replayHardship(helper, caseData))).toList();
    }

    private static void replayHardship(GameTestHelper helper, Hardship caseData) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var player = fixture.player;
            var connection = nativeConnection(helper, player);
            var target = fixture.mob(0, 0, 2);
            player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(31);
            player.setHealth(10);
            near(helper, PlayerRage.rage(player), 0, "Replay must start at zero rage");
            applyDamageAndDisplacement(fixture, connection, target, 31, 31, 110, 112.8);
            trace(caseData.name(), "first_cause", player);

            if (!caseData.d1()) player.heal(90);
            if (caseData.secondHealthLoss() > 0) {
                applyDamageAndDisplacement(fixture, connection, target, caseData.secondHealthLoss(), 0, 164.3625, 166.4625);
                near(helper, player.getHealth(), 40, "D3 needs 60 actual HP lost");
                helper.assertTrue(target.hurt(player.damageSources().playerAttack(player), 2), "Effective hit was rejected");
            } else {
                double afterDamage = caseData.d1() ? 195.3 : 154.05;
                applyDamageAndDisplacement(fixture, connection, target, 31, 31, afterDamage, caseData.beforeMisses());
            }
            player.heal(caseData.health() - player.getHealth());
            near(helper, player.getHealth(), caseData.health(), "Observed health after healing");
            near(helper, PlayerRage.rage(player), caseData.beforeMisses(), "Second cause and healing");
            trace(caseData.name(), "before_misses", player);

            double score = ServerRating.score(player);
            double expected = caseData.beforeMisses();
            double[] missGains = {18, 13.5, 9, 4.5};
            boolean qualifies = caseData.d1() || caseData.d2() || caseData.d3();
            for (int index = 0; index < caseData.misses(); index++) {
                commitMiss(player, target);
                expected += missGains[index];
                near(helper, PlayerRage.rage(player), expected < 200 ? expected : qualifies ? 200 : 160,
                        "Committed miss " + (index + 1));
            }
            near(helper, ServerRating.score(player), score, "Rage-only settlements must not rewrite rating");
            trace(caseData.name(), "crossing", player);
            var candidate = PlayerRage.takeCandidate(player);
            helper.assertTrue(candidate.isPresent() == qualifies, "Unexpected candidate: " + candidate);
            candidate.ifPresent(value -> helper.assertTrue(!value.lethal() && value.d1() == caseData.d1()
                    && value.d2() == caseData.d2() && value.d3() == caseData.d3(), "Incorrect hardship flags: " + value));
            helper.assertTrue(PlayerRage.takeCandidate(player).isEmpty(), "Crossing could be consumed twice");
            near(helper, PlayerRage.rage(player), qualifies ? 0 : 160, "Balance after candidate check");
            near(helper, player.getHealth(), caseData.health(), "Nonlethal handoff must preserve HP");
            LogUtils.getLogger().info("[Ticket14Replay] case={} candidate={}", caseData.name(), candidate);
            helper.succeed();
        }
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 100)
    public static void nativeSourcesDiminishIndependentlyAndThenDecay(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        boolean scheduled = false;
        try {
            var player = fixture.player;
            var connection = nativeConnection(helper, player);
            var target = fixture.mob(0, 0, 2);
            player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(3);
            double expected = 0;
            double[] factors = {1, 0.75, 0.5, 0.25, 0, 0};
            for (int index = 0; index < factors.length; index++) {
                double factor = factors[index];
                applyDamageAndDisplacement(fixture, connection, target, 3, 3,
                        expected + 8 * factor, expected + 10.8 * factor);
                commitMiss(player, target);
                expected += 28.8 * factor;
                near(helper, PlayerRage.rage(player), expected, "Independent miss repetition " + (index + 1));
                trace("repetition", "settlement_" + (index + 1), player);
            }
            helper.assertTrue(PlayerRage.takeCandidate(player).isEmpty(), "Repetition alone must not unlock a burst");
            helper.runAfterDelay(82, () -> {
                try (fixture) {
                    near(helper, PlayerRage.rage(player), 71.85, "First post-grace server tick decays by 0.15");
                    trace("repetition", "post_grace", player);
                    helper.succeed();
                }
            });
            scheduled = true;
        } finally {
            if (!scheduled) fixture.close();
        }
    }

    private static void applyDamageAndDisplacement(StageEightPunchGameTests.Fixture fixture,
                                                    ServerGamePacketListenerImpl connection, Mob target,
                                                    int damage, int absorption, double afterDamage, double afterMovement) {
        var player = fixture.player;
        var helper = fixture.h;
        player.setPos(fixture.at);
        player.setDeltaMovement(Vec3.ZERO);
        player.setOnGround(true);
        player.fallDistance = 0;
        player.invulnerableTime = 0;
        player.setAbsorptionAmount(absorption);
        helper.assertTrue(player.hurt(player.damageSources().mobAttack(target), damage), "Native hit was rejected");
        near(helper, PlayerRage.rage(player), afterDamage, "Damage table and repetition");
        var impulse = new ClientboundSetEntityMotionPacket(player);
        connection.send(impulse);
        Vec3 destination = player.position().add(impulse.getXa(), impulse.getYa(), impulse.getZa());
        move(connection, destination, false);
        helper.assertTrue(player.position().distanceToSqr(destination) < 1.0E-8, "Passive movement was rejected");
        near(helper, PlayerRage.rage(player), afterMovement, "Only the same cause's displacement supplement may be added");
    }

    private static void commitMiss(ServerPlayer player, Mob target) {
        var attack = PlayerRage.commit(player, AttackKind.ADVANCED, List.of(new CombatTargets.Target(target, target)));
        attack.finish(true);
        attack.finish(true);
    }

    private static void trace(String scenario, String phase, ServerPlayer player) {
        LogUtils.getLogger().info("[Ticket14Replay] case={} phase={} tick={} hp={} rage={} score={}", scenario, phase,
                ParryManager.clock(player), player.getHealth(), PlayerRage.rage(player), ServerRating.score(player));
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 15)
    public static void nativeHostileHealthAndAbsorptionUseIndependentRage(GameTestHelper h) {
        try (var fixture = new StageEightPunchGameTests.Fixture(h)) {
            ServerPlayer player = fixture.player;
            var neutral = fixture.mob(EntityType.IRON_GOLEM, 0, 0, 2);
            ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
            double score = ServerRating.score(player);
            player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(10);
            player.setAbsorptionAmount(5);
            h.assertTrue(player.hurt(player.damageSources().mobAttack(neutral), 12), "Native hit was rejected");
            near(h, player.getHealth(), 93, "Real health lost");
            near(h, player.getAbsorptionAmount(), 0, "Real absorption lost");
            near(h, PlayerRage.rage(player), 20, "Rage uses both confirmed losses");
            h.assertTrue(ServerRating.score(player) < score, "Independent damage score penalty was missing");

            var validMiss = PlayerRage.commit(player, AttackKind.NORMAL, List.of(new CombatTargets.Target(neutral, neutral)));
            validMiss.finish(true);
            validMiss.finish(true);
            near(h, PlayerRage.rage(player), 25, "Confirmed neutral aggression permits one genuine failed commitment");
            var air = PlayerRage.commit(player, AttackKind.NORMAL, List.of());
            air.finish(true);
            near(h, PlayerRage.rage(player), 25, "Unqualified air swing joined the rage ledger");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 15)
    public static void confirmedPacketDisplacementAddsOnlyTheCompoundDifference(GameTestHelper h) {
        try (var fixture = new StageEightPunchGameTests.Fixture(h)) {
            ServerPlayer player = fixture.player;
            var connection = nativeConnection(h, player);
            var mob = fixture.mob(0, 0, 2);
            h.assertTrue(player.hurt(player.damageSources().mobAttack(mob), 3), "Native hit was rejected");
            var impulse = new ClientboundSetEntityMotionPacket(player);
            connection.send(impulse);
            near(h, PlayerRage.rage(player), 8, "Velocity packet cannot grant displacement");
            Vec3 before = player.position();
            Vec3 destination = before.add(impulse.getXa(), impulse.getYa(), impulse.getZa());
            move(connection, destination, false);
            h.assertTrue(player.position().distanceToSqr(destination) < 1.0E-8, "Server did not commit the displacement");
            near(h, PlayerRage.rage(player), 10.8, "Accepted passive displacement only grants the compound supplement");
            move(connection, destination, false);
            near(h, PlayerRage.rage(player), 10.8, "Duplicate movement packet granted rage");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 15)
    public static void wallClippedDisplacementBelowThresholdAddsNoRage(GameTestHelper h) {
        try (var fixture = new StageEightPunchGameTests.Fixture(h)) {
            ServerPlayer player = fixture.player;
            var connection = nativeConnection(h, player);
            var mob = fixture.mob(0, 0, 2);
            for (int y = 1; y <= 3; y++) h.setBlock(new BlockPos(8, y, 2), Blocks.STONE);
            h.assertTrue(player.hurt(player.damageSources().mobAttack(mob), 3), "Native hit was rejected");
            var impulse = new ClientboundSetEntityMotionPacket(player);
            connection.send(impulse);
            Vec3 before = player.position();
            Vec3 requested = new Vec3(impulse.getXa(), impulse.getYa(), impulse.getZa());
            var box = player.getBoundingBox();
            var collisions = player.level().getEntityCollisions(player, box.expandTowards(requested));
            Vec3 clipped = net.minecraft.world.entity.Entity.collideBoundingBox(player, requested, box, player.level(), collisions);
            h.assertTrue(requested.horizontalDistance() >= 0.25, "The launch must reach the rage threshold without the wall");
            h.assertTrue(clipped.horizontalDistance() > 0 && clipped.horizontalDistance() < 0.25,
                    "The wall must leave a short horizontal displacement below the rage threshold");
            Vec3 destination = before.add(clipped);
            move(connection, destination, false);
            h.assertTrue(player.position().distanceToSqr(destination) < 1.0E-8, "Server did not commit the wall-clipped displacement");
            near(h, PlayerRage.rage(player), 8, "A blocked launch was credited as movement");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 15)
    public static void activeMovementCannotSpendAnImpulseAsRage(GameTestHelper h) {
        try (var fixture = new StageEightPunchGameTests.Fixture(h)) {
            ServerPlayer player = fixture.player;
            var connection = nativeConnection(h, player);
            var mob = fixture.mob(0, 0, 2);
            h.assertTrue(player.hurt(player.damageSources().mobAttack(mob), 3), "Native hit was rejected");
            var impulse = new ClientboundSetEntityMotionPacket(player);
            connection.send(impulse);
            Vec3 destination = player.position().add(0.5, impulse.getYa(), impulse.getZa());
            move(connection, destination, false);
            h.assertTrue(player.position().distanceToSqr(destination) < 1.0E-8, "Server did not commit the voluntary movement");
            near(h, PlayerRage.rage(player), 8, "Off-trajectory movement was credited as a passive impulse");
            h.succeed();
        }
    }

    private static ServerGamePacketListenerImpl nativeConnection(GameTestHelper h, ServerPlayer player) {
        // Keep native send for the outbound impulse and register before packet handling updates chunk tracking.
        var listener = new ServerGamePacketListenerImpl(player.server, new Connection(PacketFlow.SERVERBOUND), player,
                CommonListenerCookie.createInitial(player.getGameProfile(), false));
        player.serverLevel().addNewPlayer(player);
        h.assertTrue(player.serverLevel().players().contains(player), "Movement fixture must be tracked by the server level");
        return listener;
    }

    private static void move(ServerGamePacketListenerImpl connection, Vec3 at, boolean onGround) {
        connection.resetPosition();
        connection.handleMovePlayer(new ServerboundMovePlayerPacket.Pos(at.x, at.y, at.z, onGround));
    }

    private static void near(GameTestHelper h, double value, double expected, String context) {
        StageEightPunchGameTests.near(h, value, expected, context);
    }

    private Ticket14RageGameTests() {}
}
