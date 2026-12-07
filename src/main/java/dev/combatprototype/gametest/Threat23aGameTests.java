package dev.combatprototype.gametest;

import com.mojang.logging.LogUtils;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.BStepManager;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.threat.ThreatEvent;
import dev.combatprototype.threat.ThreatEvent.Obstruction;
import dev.combatprototype.threat.ThreatEvent.Outcome;
import dev.combatprototype.threat.ThreatEvent.Precision;
import dev.combatprototype.threat.ThreatEvent.Stage;
import dev.combatprototype.threat.ThreatEvents;
import dev.combatprototype.threat.ThreatLedger;
import dev.combatprototype.threat.VanillaMeleeThreats;
import dev.combatprototype.threat.VanillaThreats;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;

@GameTestHolder("combatprototype_23a")
@PrefixGameTestTemplate(false)
public final class Threat23aGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final Logger LOGGER = LogUtils.getLogger();

    private enum ArrowCase {
        HIT(Outcome.HIT, Obstruction.CLEAR, null),
        ACTIVE_EXIT(Outcome.GEOMETRIC_AVOIDANCE, Obstruction.CLEAR, Precision.EXTREME),
        B_STEP(Outcome.B_STEP_IMMUNE, Obstruction.CLEAR, Precision.EXTREME),
        WALL(Outcome.BLOCKED, Obstruction.BLOCK, null),
        THIRD_PARTY(Outcome.BLOCKED, Obstruction.OTHER_ENTITY, null),
        ORIGINAL_MISS(null, null, null),
        SHIELD(Outcome.BLOCKED, Obstruction.SHIELD, null),
        ADVANCED_IMMUNITY(Outcome.HIGHER_IMMUNITY, Obstruction.CLEAR, null);

        final Outcome outcome;
        final Obstruction obstruction;
        final Precision precision;

        ArrowCase(Outcome outcome, Obstruction obstruction, Precision precision) {
            this.outcome = outcome;
            this.obstruction = obstruction;
            this.precision = precision;
        }

        boolean walks() {
            return this == ACTIVE_EXIT || this == WALL || this == THIRD_PARTY || this == ORIGINAL_MISS;
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 12)
    public static void arrowNativeHit(GameTestHelper h) { arrow(h, ArrowCase.HIT); }

    @GameTest(template = ARENA, timeoutTicks = 12)
    public static void arrowAcceptedSidestep(GameTestHelper h) { arrow(h, ArrowCase.ACTIVE_EXIT); }

    @GameTest(template = ARENA, timeoutTicks = 26)
    public static void arrowBStepNativeDamageVeto(GameTestHelper h) { arrow(h, ArrowCase.B_STEP); }

    @GameTest(template = ARENA, timeoutTicks = 12)
    public static void arrowWallBeforeOldBox(GameTestHelper h) { arrow(h, ArrowCase.WALL); }

    @GameTest(template = ARENA, timeoutTicks = 12)
    public static void arrowThirdPartyBeforeOldBox(GameTestHelper h) { arrow(h, ArrowCase.THIRD_PARTY); }

    @GameTest(template = ARENA, timeoutTicks = 12)
    public static void arrowAlreadyOffTarget(GameTestHelper h) { arrow(h, ArrowCase.ORIGINAL_MISS); }

    @GameTest(template = ARENA, timeoutTicks = 12)
    public static void arrowNativeShieldBlock(GameTestHelper h) { arrow(h, ArrowCase.SHIELD); }

    @GameTest(template = ARENA, timeoutTicks = 12)
    public static void arrowAdvancedImmunity(GameTestHelper h) { arrow(h, ArrowCase.ADVANCED_IMMUNITY); }

    private static void arrow(GameTestHelper h, ArrowCase scenario) {
        var fixture = new StageEightPunchGameTests.Fixture(h);
        if (scenario == ArrowCase.B_STEP) {
            ServerRating.basicParry(fixture.player, PerfectCounterattack.nextActionId());
            h.runAfterDelay(11, () -> arrow(h, scenario, fixture));
        } else {
            arrow(h, scenario, fixture);
        }
    }

    private static void arrow(GameTestHelper h, ArrowCase scenario, StageEightPunchGameTests.Fixture fixture) {
        ServerPlayer player = fixture.player;
        Arrow arrow = new Arrow(EntityType.ARROW, h.getLevel());
        try {
            if (scenario == ArrowCase.SHIELD) {
                player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                player.startUsingItem(InteractionHand.OFF_HAND);
                for (int i = 0; i < 6; i++) player.doTick();
                h.assertTrue(player.isBlocking(), "Shield did not reach native active state");
            }
            if (scenario == ArrowCase.ADVANCED_IMMUNITY) {
                var evasion = EvasiveEffects.start(player, ParryOutcome.DODGE);
                h.assertTrue(evasion != null && evasion.isActive(), "Advanced dodge did not start");
            }
            h.getLevel().addNewPlayer(player);
            var owner = fixture.mob(EntityType.SKELETON, -3, 0, 6);
            arrow.setOwner(owner);
            arrow.setNoGravity(true);
            arrow.setBaseDamage(2);
            Vec3 center = player.position();
            double lateral = scenario == ArrowCase.ORIGINAL_MISS ? -2 : 0;
            arrow.setPos(center.add(lateral, 1, 5));
            arrow.setDeltaMovement(0, 0, -2);
            // The test clocks two real AbstractArrow sweeps without registering the arrow for an
            // extra entity-system tick. The owner, player, and interception target are in the level.
            arrow.tick();
            ThreatEvent firstSweep = latest(h, arrow);
            long launched = ThreatEvents.now(h.getLevel().getServer());
            h.assertTrue(firstSweep.commitmentTick() == launched && firstSweep.decisionTick() == launched
                            && firstSweep.stage() == Stage.RESOLVED && firstSweep.observations().isEmpty(),
                    "Empty initial arrow sweep did not resolve at its native tick");
            if (scenario == ArrowCase.WALL) {
                h.getLevel().setBlockAndUpdate(BlockPos.containing(center.add(0, 1, 1)), Blocks.STONE.defaultBlockState());
            }
            var interceptor = scenario == ArrowCase.THIRD_PARTY ? fixture.mob(EntityType.COW, 0, 0, 1.5) : null;
            float interceptorHealth = interceptor == null ? 0 : interceptor.getHealth();
            h.runAfterDelay(1, () -> {
                boolean deferred = false;
                try {
                    if (scenario.walks()) walk(h, player, new Vec3(.9, 0, 0));
                    if (scenario == ArrowCase.B_STEP) startBStep(h, player);
                    AABB actual = player.getBoundingBox();
                    float health = player.getHealth();
                    Vec3 from = arrow.position();
                    arrow.setDeltaMovement(0, 0, -5);
                    arrow.tick();
                    var observed = latest(h, arrow);
                    h.assertTrue(observed.key().attackId() == firstSweep.key().attackId()
                                    && observed.key().phaseId() == firstSweep.key().phaseId() + 1,
                            "New arrow sweep was not a distinct decision in the original flight");
                    h.assertTrue(observed.source().adapter().equals(VanillaThreats.ARROW), "Incorrect arrow adapter");
                    h.assertTrue(observed.commitmentTick() == launched, "Arrow commitment was retimed");
                    verifySample(h, player, observed, "arrow_" + scenario.name().toLowerCase(java.util.Locale.ROOT),
                            scenario.outcome, scenario.obstruction, scenario.precision);
                    if (scenario == ArrowCase.HIT) {
                        h.assertTrue(player.getHealth() < health, "Native arrow did not take health");
                    } else {
                        h.assertTrue(player.getHealth() == health, "Avoided or blocked arrow took health");
                    }
                    if (interceptor != null) {
                        h.assertTrue(interceptor.getHealth() < interceptorHealth, "Native arrow did not hit the first entity");
                    }
                    if (scenario == ArrowCase.ORIGINAL_MISS) {
                        var testSweep = new ThreatEvent.Sweep(from, from.add(0, 0, -5), (double) .3F);
                        h.assertTrue(!testSweep.intersects(actual.move(-.9, 0, 0)) && !testSweep.intersects(actual),
                                "Original-miss control intersected the player's old or current box");
                    }
                    if (scenario == ArrowCase.B_STEP || scenario == ArrowCase.ACTIVE_EXIT) {
                        double beforeReward = ServerRating.score(player);
                        h.runAfterDelay(1, () -> {
                            try (fixture) {
                                var consumed = ledger(h).event(observed.key()).orElseThrow();
                                h.assertTrue(consumed.consumedPlayers().contains(player.getUUID()),
                                        "Server rating did not consume the original arrow phase");
                                h.assertTrue(ServerRating.score(player) - beforeReward == 1.875,
                                        "Native extreme arrow avoidance did not settle exactly one credible Tick");
                                if (scenario == ArrowCase.B_STEP) {
                                    h.assertTrue(BStepManager.cooldownRemaining(player) == 24,
                                            "Verified native arrow contact did not reduce the original 50T cooldown to 25T");
                                    h.assertTrue(BStepManager.reinforcement(player) > 0,
                                            "Verified native arrow contact did not issue a reinforcement token");
                                }
                                h.succeed();
                            }
                        });
                        deferred = true;
                    } else h.succeed();
                } finally {
                    arrow.discard();
                    if (!deferred) fixture.close();
                }
            });
        } catch (RuntimeException | Error failure) {
            arrow.discard();
            fixture.close();
            throw failure;
        }
    }

    private static void startBStep(GameTestHelper h, ServerPlayer player) {
        h.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.B, "B-step fixture did not settle at B");
        long now = ThreatEvents.now(h.getLevel().getServer());
        var timeline = ParryManager.timeline(player);
        timeline.pressAt(1, now - 31, now);
        timeline.advance(now);
        ParryManager.handle(player, new ParryInputPayload(2, ParryInputPayload.COOLDOWN_PRESS, now, 0, 1, 0));
        h.assertTrue(BStepManager.protectionRemaining(player) > 0, "Server input did not start the B-step");
    }

    private static void walk(GameTestHelper h, ServerPlayer player, Vec3 offset) {
        Vec3 destination = player.position().add(offset);
        player.connection.resetPosition();
        player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Pos(destination.x, destination.y, destination.z, true));
        h.assertTrue(player.position().distanceToSqr(destination) < 1.0E-8, "Vanilla rejected the walking packet");
    }

    private record Strike(long tick, float damage) {}

    @GameTest(template = ARENA, timeoutTicks = 42)
    public static void golemWindupKeepsNativeDamageAndImpactCadence(GameTestHelper h) {
        var fixture = new StageEightPunchGameTests.Fixture(h);
        ServerPlayer baselineTarget = StageFiveEvasionGameTests.player(h);
        baselineTarget.setPos(fixture.at);
        baselineTarget.setOnGround(true);
        var baseline = new GolemGoal(h, baselineTarget);
        var adapted = new GolemGoal(h, fixture.player);
        long started = ThreatEvents.now(h.getLevel().getServer());
        int windup = VanillaMeleeThreats.GOLEM_WINDUP_TICKS;
        for (int elapsed = 0; elapsed <= 20 + windup; elapsed++) {
            int age = elapsed;
            Runnable frame = () -> {
                boolean finish = age == 20 + windup;
                try {
                    baselineTarget.tick();
                    fixture.player.tick();
                    baseline.tick(started, true);
                    adapted.tick(started, false);
                    if (age == 0) {
                        var commitment = latest(h, adapted.golem);
                        h.assertTrue(adapted.golem.getAttackAnimationTick() > 0, "Golem animation did not start at commitment");
                        h.assertTrue(adapted.strikes.isEmpty() && commitment.stage() == Stage.COMMITTED,
                                "Golem damaged before its telegraph");
                        h.assertTrue(commitment.decisionTick() - commitment.commitmentTick() == windup,
                                "Golem commitment had the wrong windup deadline");
                    }
                    if (age == windup || finish) {
                        verifySample(h, fixture.player, latest(h, adapted.golem), "golem_hit_" + age,
                                Outcome.HIT, Obstruction.CLEAR, null);
                    }
                    if (finish) {
                        List<Strike> nativeStrikes = List.of(new Strike(0, .5F), new Strike(20, .5F));
                        List<Strike> delayedStrikes = List.of(new Strike(windup, .5F), new Strike(20 + windup, .5F));
                        LOGGER.info("THREAT23A cadence native={} windup={} adapted={}", baseline.strikes, windup, adapted.strikes);
                        h.assertTrue(baseline.strikes.equals(nativeStrikes) && adapted.strikes.equals(delayedStrikes),
                                "Windup changed the native damage or spacing: " + baseline.strikes + " -> " + adapted.strikes);
                        h.succeed();
                    }
                } catch (RuntimeException | Error failure) {
                    finish = true;
                    throw failure;
                } finally {
                    if (finish) {
                        baseline.close();
                        adapted.close();
                        StageFiveEvasionGameTests.cleanup(baselineTarget);
                        fixture.close();
                    }
                }
            };
            if (elapsed == 0) frame.run(); else h.runAfterDelay(elapsed, frame);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 12)
    public static void golemCannotCommitOutsideNativeReach(GameTestHelper h) {
        try (var fixture = new StageEightPunchGameTests.Fixture(h);
             var adapted = new GolemGoal(h, fixture.player)) {
            var player = fixture.player;
            var golem = adapted.golem;
            golem.setPos(player.position().add(0, 0, 4));
            golem.getSensing().tick();
            h.assertTrue(golem.getTarget() == player && golem.hasLineOfSight(player)
                            && !golem.isWithinMeleeAttackRange(player),
                    "Golem must see its target while already outside native reach");
            h.assertTrue(!VanillaMeleeThreats.startWindup(adapted.goal, golem, player),
                    "The adapter committed an out-of-range strike");
            adapted.tick(ThreatEvents.now(h.getLevel().getServer()), false);
            h.assertTrue(golem.getAttackAnimationTick() == 0 && adapted.strikes.isEmpty()
                            && ledger(h).events().stream().noneMatch(phase -> phase.source().directEntity().equals(golem.getUUID())),
                    "The native goal published a threat or started a strike against an out-of-range player");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void golemPacketExitBeforeLastThreeTicks(GameTestHelper h) {
        golemExit(h, 5, Precision.NORMAL);
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void golemPacketExitWithinLastThreeTicks(GameTestHelper h) {
        golemExit(h, 2, Precision.EXTREME);
    }

    private static void golemExit(GameTestHelper h, int ticksBeforeImpact, Precision precision) {
        var fixture = new StageEightPunchGameTests.Fixture(h);
        h.getLevel().addNewPlayer(fixture.player);
        var adapted = new GolemGoal(h, fixture.player);
        long started = ThreatEvents.now(h.getLevel().getServer());
        int windup = VanillaMeleeThreats.GOLEM_WINDUP_TICKS;
        for (int elapsed = 0; elapsed <= windup; elapsed++) {
            int age = elapsed;
            Runnable frame = () -> {
                boolean finish = age == windup;
                try {
                    if (age == windup - ticksBeforeImpact) walk(h, fixture.player, new Vec3(0, 0, -1));
                    adapted.tick(started, false);
                    if (finish) {
                        ThreatEvent resolved = latest(h, adapted.golem);
                        verifySample(h, fixture.player, resolved, "golem_exit_" + ticksBeforeImpact,
                                Outcome.GEOMETRIC_AVOIDANCE, Obstruction.CLEAR, precision);
                        long moved = resolved.observations().get(fixture.player.getUUID()).movement().tick();
                        h.assertTrue(resolved.decisionTick() - moved == ticksBeforeImpact && adapted.strikes.isEmpty(),
                                "Packet exit had the wrong timing or took damage");
                        h.succeed();
                    }
                } catch (RuntimeException | Error failure) {
                    finish = true;
                    throw failure;
                } finally {
                    if (finish) {
                        adapted.close();
                        fixture.close();
                    }
                }
            };
            if (elapsed == 0) frame.run(); else h.runAfterDelay(elapsed, frame);
        }
    }

    private static final class GolemGoal implements AutoCloseable {
        final IronGolem golem;
        final ServerPlayer target;
        final MeleeAttackGoal goal;
        final List<Strike> strikes = new ArrayList<>();

        GolemGoal(GameTestHelper h, ServerPlayer target) {
            this.target = target;
            target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
            golem = new IronGolem(EntityType.IRON_GOLEM, h.getLevel());
            golem.setPos(target.position().add(0, 0, 1.5));
            golem.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(1);
            golem.setTarget(target);
            h.assertTrue(golem.getTarget() == target && golem.isWithinMeleeAttackRange(target),
                    "Golem fixture was outside native goal range");
            // Drive the existing goal on consecutive server ticks without a second copy from its selector.
            goal = new MeleeAttackGoal(golem, 1, true);
            goal.start();
        }

        void tick(long started, boolean nativeOnly) {
            target.doTick();
            float health = target.getHealth();
            golem.getSensing().tick();
            String switchName = VanillaMeleeThreats.DISABLE_GOLEM;
            String oldValue = nativeOnly ? System.setProperty(switchName, "true") : null;
            try {
                goal.tick();
            } finally {
                if (nativeOnly) {
                    if (oldValue == null) System.clearProperty(switchName);
                    else System.setProperty(switchName, oldValue);
                }
            }
            if (target.getHealth() < health) {
                long now = ThreatEvents.now(target.serverLevel().getServer());
                strikes.add(new Strike(now - started, health - target.getHealth()));
            }
        }

        @Override
        public void close() {
            goal.stop();
            golem.discard();
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 12)
    public static void zombieNativeMeleeHasSameTickEvidence(GameTestHelper h) {
        try (var fixture = new StageEightPunchGameTests.Fixture(h)) {
            var zombie = fixture.mob(0, 0, 1);
            zombie.setTarget(fixture.player);
            h.assertTrue(zombie.doHurtTarget(fixture.player), "Native zombie attack did not connect");
            var phase = latest(h, zombie);
            h.assertTrue(phase.source().adapter().equals(VanillaThreats.MELEE)
                    && phase.commitmentTick() == phase.decisionTick(), "Zombie attack claimed a prior windup");
            verifySample(h, fixture.player, phase, "zombie_hit", Outcome.HIT, Obstruction.CLEAR, null);
            h.succeed();
        }
    }

    private static ThreatLedger ledger(GameTestHelper h) {
        return ThreatEvents.ledger(h.getLevel().getServer());
    }

    private static ThreatEvent latest(GameTestHelper h, Entity direct) {
        return ledger(h).events().stream().filter(phase -> phase.source().directEntity().equals(direct.getUUID()))
                .reduce((previous, next) -> next).orElseThrow(() -> new IllegalStateException("Missing native threat " + direct));
    }

    private static void verifySample(GameTestHelper h, ServerPlayer player, ThreatEvent phase, String label,
                                     Outcome outcome, Obstruction obstruction, Precision precision) {
        ThreatEvent.Observation observation = phase.observations().get(player.getUUID());
        long now = ThreatEvents.now(h.getLevel().getServer());
        var proof = ledger(h).previewBest(player.getUUID(), player.serverLevel().dimension(), now);
        LOGGER.info("THREAT23A label={} expected={} proof={} key={} commit={} decision={} committed={} actual={} observation={}",
                label, precision, proof.orElse(null), phase.key(), phase.commitmentTick(), phase.decisionTick(),
                phase.committedGeometry(), phase.actualGeometry(), observation);
        h.assertTrue(phase.stage() == Stage.RESOLVED && phase.decisionTick() == now,
                "Native evidence did not resolve at the authoritative server tick");
        if (outcome == null) {
            h.assertTrue(observation == null, "An off-target trajectory invented a player outcome");
        } else {
            h.assertTrue(observation != null && observation.outcome() == outcome && observation.obstruction() == obstruction,
                    "Unexpected native outcome under " + label + ": " + observation);
        }
        if (precision == null) {
            h.assertTrue(proof.isEmpty(), "Negative sample qualified for avoidance " + label);
        } else {
            h.assertTrue(proof.isPresent() && proof.get().key().equals(phase.key()) && proof.get().precision() == precision,
                    "Positive sample lacked qualifying evidence " + label);
        }
    }

    private Threat23aGameTests() {}
}
