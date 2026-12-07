package dev.combatprototype.gametest;

import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.DefenseProtection;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.input.ServerInputArbiter;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static dev.combatprototype.gametest.StageEightPunchGameTests.near;
import static dev.combatprototype.network.DerivedSkillInputPayload.DIRECT_ATTACK;

@GameTestHolder("combatprototype_23a")
@PrefixGameTestTemplate(false)
public final class Ticket11TimeStopGameTests {
    static final String ARENA = "stage_two_arena";

    @GameTest(template = ARENA, batch = "ticket_11_rated_startup", timeoutTicks = 49)
    public static void ratedRightClickProtectsOnlyFirstSixTicks(GameTestHelper helper) {
        withS(helper, fixture -> {
            var player = fixture.player;
            var target = fixture.mob(0, 0, 3);
            var damage = player.damageSources().magic();
            double health = player.getHealth();
            var stop = start(helper, player, 1);
            helper.assertTrue(EntityFreezeManager.hasSource(target, stop.source()), "Right-click did not freeze the target immediately");
            helper.assertTrue(DefenseProtection.immuneTo(player, damage) && !player.hurt(damage, 5),
                    "The right-click tick did not block normal damage");
            near(helper, player.getHealth(), health, "Health on the activation tick");

            Ticket11DirectGameTests.click(player, 2, DIRECT_ATTACK);
            var execution = TimeStopManager.execution(player, stop.source());
            helper.assertTrue(!TimeStopGrabManager.isActorActive(player) && execution != null
                            && execution.transaction().derived() == null && EntityFreezeManager.hasSource(target, stop.source()),
                    "A direct grab bypassed the running transaction or claimed its derived slot");

            after(helper, fixture, 5, () -> {
                helper.assertTrue(DefenseProtection.immuneTo(player, damage) && !player.hurt(damage, 5),
                        "The sixth startup tick did not block normal damage");
                near(helper, player.getHealth(), health, "Health on the last protected tick");
            });
            after(helper, fixture, 6, () -> {
                helper.assertTrue(stop.source().equals(TimeStopManager.sourceId(player))
                                && EntityFreezeManager.hasSource(target, stop.source()),
                        "The world stop ended with startup protection");
                helper.assertTrue(!DefenseProtection.immuneTo(player, damage) && player.hurt(damage, 5),
                        "Normal damage did not resume at tick six");
                near(helper, player.getHealth(), health - 5, "Health after startup protection");
                succeed(helper, fixture);
            });
        });
    }

    @GameTest(template = ARENA, batch = "ticket_11_rated_lifetime", timeoutTicks = 250)
    public static void ratedStopExpiresAndCanRestartAfterNewSLock(GameTestHelper helper) {
        withS(helper, fixture -> {
            var player = fixture.player;
            var target = fixture.mob(0, 0, 3);
            double startingScore = ServerRating.score(player);
            var first = start(helper, player, 1);
            near(helper, first.remainingTicks(), 180, "First normal stop duration");
            helper.assertTrue(EntityFreezeManager.hasSource(target, first.source()), "First stop did not hold the target");

            after(helper, fixture, 179, () -> {
                var ending = TimeStopManager.snapshot(player);
                helper.assertTrue(ending != null && first.source().equals(ending.source()) && ending.remainingTicks() == 1
                                && EntityFreezeManager.hasSource(target, first.source()),
                        "First stop or its target lease ended before the 180-tick cap");
            });
            after(helper, fixture, 180, () -> {
                helper.assertTrue(TimeStopManager.snapshot(player) == null && !EntityFreezeManager.isFrozen(target),
                        "Natural expiration left the stop or target frozen");
                near(helper, ServerRating.score(player), startingScore - 900, "First normal stop fee");
                near(helper, ParryManager.ordinaryBalance(player), 0, "Ordinary cooldown immediately after rated expiration");
                redeem(player, 200);
                after(helper, fixture, 11, () -> redeem(player, 200));
                after(helper, fixture, 22, () -> {
                    redeem(player, 100);
                    helper.assertTrue(ServerRating.snapshot(player).effectiveRank() != RatingRank.S,
                            "Re-earned score took effect before a new S lock");
                });
                after(helper, fixture, 33, () -> {
                    assertS(helper, player);
                    var second = start(helper, player, 2);
                    helper.assertTrue(!first.source().equals(second.source())
                                    && EntityFreezeManager.sources(target).equals(Set.of(second.source())),
                            "A fresh S lock did not immediately produce a new, independent stop");
                    press(helper, player, 3);
                    helper.assertTrue(TimeStopManager.snapshot(player) == null && !EntityFreezeManager.isFrozen(target),
                            "Right-click did not cancel the second stop and release its lease");
                    near(helper, ParryManager.ordinaryBalance(player), 0, "Ordinary cooldown immediately after rated cancellation");
                    succeed(helper, fixture);
                });
            });
        });
    }

    @GameTest(template = ARENA, batch = "ticket_11_rated_overlap", timeoutTicks = 49)
    public static void ratedStopCancelReleasesOnlyItsSource(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var first = fixture.player;
        var second = StageFiveEvasionGameTests.player(helper);
        double radius = CombatConfig.TIME_STOP_RADIUS.get();
        var secondCenter = fixture.at.add(0, radius + 2, 0);
        var shared = fixture.mob(0, (radius + 2) / 2, 0);
        second.setPos(secondCenter);
        second.setOnGround(true);
        rankToS(helper, fixture, () -> {
            try {
                var firstStop = start(helper, first, 1);
                helper.assertTrue(EntityFreezeManager.sources(shared).equals(Set.of(firstStop.source())),
                        "The first stop did not hold the shared target");
                var secondStop = start(helper, second, 1);
                helper.assertTrue(!firstStop.source().equals(secondStop.source())
                                && EntityFreezeManager.sources(shared).equals(Set.of(firstStop.source(), secondStop.source())),
                        "The second stop did not acquire its own overlapping lease");

                first.setPos(fixture.at.add(0, 3, 0));
                second.setPos(secondCenter.add(0, -3, 0));
                helper.assertTrue(first.position().distanceTo(secondStop.center()) < secondStop.radius()
                                && second.position().distanceTo(firstStop.center()) < firstStop.radius(),
                        "Both owners must be inside the other stop's radius");
                TimeStopManager.observe(first);
                TimeStopManager.observe(second);
                helper.assertTrue(!EntityFreezeManager.isFrozen(first) && !EntityFreezeManager.isFrozen(second),
                        "Legal rated owners froze each other inside the overlapping spheres");

                press(helper, first, 2);
                helper.assertTrue(EntityFreezeManager.sources(first).equals(Set.of(secondStop.source())),
                        "The former owner was not immediately frozen by the surviving source");
                helper.assertTrue(TimeStopManager.snapshot(first) == null
                                && secondStop.source().equals(TimeStopManager.sourceId(second))
                                && EntityFreezeManager.sources(shared).equals(Set.of(secondStop.source())),
                        "Canceling one owner removed the surviving owner's stop or lease");
                press(helper, second, 2);
                helper.assertTrue(!EntityFreezeManager.isFrozen(first) && !EntityFreezeManager.isFrozen(shared),
                        "The last cancellation did not thaw the former owner and shared target");
                succeed(helper, fixture);
            } finally {
                StageFiveEvasionGameTests.cleanup(second);
            }
        }, first, second);
    }

    @GameTest(template = ARENA, batch = "ticket_11_rated_counter", timeoutTicks = 60)
    public static void ratedCounterHandsOffOnlyLegacyFreezeAtSixTickBoundary(GameTestHelper helper) {
        withS(helper, fixture -> {
            var caster = fixture.player;
            var expired = opposingPlayer(fixture, -2);
            var lastTick = opposingPlayer(fixture, 0);
            boolean previousPvp = caster.server.isPvpAllowed();
            Runnable cleanup = () -> {
                try {
                    StageFiveEvasionGameTests.cleanup(lastTick);
                    StageFiveEvasionGameTests.cleanup(expired);
                } finally {
                    caster.server.setPvpAllowed(previousPvp);
                }
            };
            try {
                caster.server.setPvpAllowed(true);
                var shared = fixture.mob(2, 0, 3);
                double oldOnlyOffset = 2 - CombatConfig.TIME_STOP_RADIUS.get();
                helper.getLevel().getChunkAt(BlockPos.containing(fixture.at.add(0, 0, oldOnlyOffset)));
                var oldOnly = fixture.mob(0, 0, oldOnlyOffset);
                var original = start(helper, caster, 1);
                helper.assertTrue(EntityFreezeManager.hasSource(expired, original.source())
                                && EntityFreezeManager.hasSource(lastTick, original.source())
                                && EntityFreezeManager.hasSource(oldOnly, original.source())
                                && EntityFreezeManager.hasSource(shared, original.source()),
                        "The rated stop missed one of its initial leases");
                press(helper, expired, 1);
                after(helper, fixture, cleanup, 1, () -> {
                    press(helper, lastTick, 1);
                    helper.assertTrue(!TimeStopManager.hasOwnedSession(lastTick) && ParryManager.counterCooldownRemaining(lastTick) == 0,
                            "Opening the counter triggered a handoff or cooldown before a hit");
                });
                after(helper, fixture, cleanup, 6, () -> {
                    double expiredHealth = expired.getHealth();
                    expired.hurt(expired.damageSources().playerAttack(caster), 5);
                    helper.assertTrue(expired.getHealth() < expiredHealth && original.source().equals(TimeStopManager.sourceId(caster))
                                    && ParryManager.counterCooldownRemaining(expired) == 0,
                            "A hit at counter tick six still handed off or started the independent cooldown");

                    double lastTickScore = ServerRating.score(lastTick);
                    double lastTickHealth = lastTick.getHealth();
                    lastTick.hurt(lastTick.damageSources().playerAttack(caster), 5);
                    var replacement = TimeStopManager.snapshot(lastTick);
                    helper.assertTrue(lastTick.getHealth() == lastTickHealth && TimeStopManager.snapshot(caster) == null
                                    && replacement != null && replacement.remainingTicks() == 180,
                            "An enemy hit on the last valid counter tick did not start a full legacy replacement");
                    helper.assertTrue(EntityFreezeManager.sources(shared).equals(Set.of(replacement.source()))
                                    && EntityFreezeManager.hasSource(caster, replacement.source())
                                    && !EntityFreezeManager.isFrozen(lastTick) && !EntityFreezeManager.isFrozen(oldOnly),
                            "The handoff did not replace just the old source and its world leases");
                    helper.assertTrue(TimeStopManager.execution(lastTick, replacement.source()) == null,
                            "The legacy replacement granted a rated transaction or derived slot");
                    near(helper, ServerRating.score(lastTick), lastTickScore, "Counter did not award rating");
                    near(helper, ParryManager.counterCooldownRemaining(lastTick), 300, "Successful counter's independent cooldown");
                    near(helper, ParryManager.counterCooldownRemaining(caster), 0, "Original caster's independent cooldown");
                    cleanup.run();
                    succeed(helper, fixture);
                });
            } catch (RuntimeException | Error failure) {
                cleanup.run();
                throw failure;
            }
        });
    }

    @GameTest(template = ARENA, batch = "ticket_11_rated_allies", timeoutTicks = 49)
    public static void ratedStopHonorsConfigurableAllyExemption(GameTestHelper helper) {
        withS(helper, fixture -> {
            var caster = fixture.player;
            var ally = opposingPlayer(fixture, 0);
            var scoreboard = helper.getLevel().getScoreboard();
            var team = scoreboard.addPlayerTeam("ticket11_rated_allies");
            boolean previousExemption = CombatConfig.TIME_STOP_EXEMPT_TEAMMATES.get();
            try {
                scoreboard.addPlayerToTeam(caster.getScoreboardName(), team);
                scoreboard.addPlayerToTeam(ally.getScoreboardName(), team);
                helper.assertTrue(caster.isAlliedTo(ally), "Expected a same-team player in the ally fixture");
                var neutral = fixture.mob(2, 0, 3);
                CombatConfig.TIME_STOP_EXEMPT_TEAMMATES.set(false);
                var stop = start(helper, caster, 1);
                helper.assertTrue(EntityFreezeManager.hasSource(ally, stop.source()), "Disabled ally exemption should freeze teammates");
                CombatConfig.TIME_STOP_EXEMPT_TEAMMATES.set(true);
                TimeStopManager.observe(ally);
                helper.assertTrue(!EntityFreezeManager.isFrozen(ally) && EntityFreezeManager.hasSource(neutral, stop.source())
                                && stop.source().equals(TimeStopManager.sourceId(caster)),
                        "Enabled ally exemption did not release only the teammate");
                press(helper, caster, 2);
            } finally {
                CombatConfig.TIME_STOP_EXEMPT_TEAMMATES.set(previousExemption);
                scoreboard.removePlayerTeam(team);
                StageFiveEvasionGameTests.cleanup(ally);
            }
            succeed(helper, fixture);
        });
    }

    private static ServerPlayer opposingPlayer(StageEightPunchGameTests.Fixture fixture, double xOffset) {
        var player = StageFiveEvasionGameTests.player(fixture.h);
        var position = fixture.at.add(xOffset, 0, 4);
        player.moveTo(position.x, position.y, position.z, 180, 0);
        fixture.h.getLevel().addNewPlayer(player);
        return player;
    }

    static void withS(GameTestHelper helper, Consumer<StageEightPunchGameTests.Fixture> test) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        rankToS(helper, fixture, () -> test.accept(fixture), fixture.player);
    }

    private static void rankToS(GameTestHelper helper, StageEightPunchGameTests.Fixture fixture, Runnable test,
                                ServerPlayer... players) {
        for (var player : players) ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
        after(helper, fixture, 11, () -> {
            for (var player : players) redeem(player, 200);
        });
        after(helper, fixture, 22, () -> {
            for (var player : players) redeem(player, 100);
        });
        after(helper, fixture, 33, () -> {
            for (var player : players) assertS(helper, player);
            test.run();
        });
    }

    private static void assertS(GameTestHelper helper, ServerPlayer player) {
        helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.S, "Expected an effective S rank");
    }

    private static void redeem(ServerPlayer player, int ticks) {
        ServerRating.redeemDodge(player, PerfectCounterattack.nextActionId(), ticks, true);
    }

    private static TimeStopManager.Snapshot start(GameTestHelper helper, ServerPlayer player, long token) {
        press(helper, player, token);
        var stop = TimeStopManager.snapshot(player);
        helper.assertTrue(stop != null, "An eligible server right-click did not immediately start rated time stop");
        return stop;
    }

    private static void press(GameTestHelper helper, ServerPlayer player, long token) {
        var input = new ParryInputPayload(token, ParryInputPayload.PRESS, ParryManager.clock(player));
        helper.assertTrue(ServerInputArbiter.parry(player, input), "Right-click was not accepted by the server arbiter");
        ParryManager.handle(player, input);
    }

    static void after(GameTestHelper helper, StageEightPunchGameTests.Fixture fixture, int ticks, Runnable test) {
        after(helper, fixture, () -> {}, ticks, test);
    }

    private static void after(GameTestHelper helper, StageEightPunchGameTests.Fixture fixture, Runnable cleanup, int ticks,
                              Runnable test) {
        helper.runAfterDelay(ticks, () -> {
            try {
                test.run();
            } catch (RuntimeException | Error failure) {
                try { cleanup.run(); }
                finally { fixture.close(); }
                throw failure;
            }
        });
    }

    static void succeed(GameTestHelper helper, StageEightPunchGameTests.Fixture fixture) {
        fixture.close();
        helper.succeed();
    }

    private Ticket11TimeStopGameTests() {}
}
