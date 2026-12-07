package dev.combatprototype.gametest;

import dev.combatprototype.ability.Ability;
import dev.combatprototype.ability.AbilityTransaction;
import dev.combatprototype.attack.PveDamage;
import dev.combatprototype.attack.SlashVolume;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.BodyslamManager;
import dev.combatprototype.defense.DefenseProtection;
import dev.combatprototype.defense.DomainSkills;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import dev.combatprototype.dimensioncut.DimensionCutTargets;
import dev.combatprototype.input.ServerInputArbiter;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.ultimate.BodyslamTimeline;
import dev.combatprototype.ultimate.UltimateCooldown;
import java.util.List;
import java.util.Set;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static dev.combatprototype.gametest.StageEightPunchGameTests.near;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.ARENA;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.after;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.succeed;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.withS;
import static dev.combatprototype.gametest.Ticket12UltimateInputGameTests.edge;
import static dev.combatprototype.gametest.Ticket12UltimateInputGameTests.withSss;
import static dev.combatprototype.network.DerivedSkillInputPayload.*;

@GameTestHolder("combatprototype_23a")
@PrefixGameTestTemplate(false)
public final class Ticket13UltimateGameTests {
    @GameTest(template = ARENA, batch = "ticket_13_qualification", timeoutTicks = 90)
    public static void retainedSssWithLessThan1500CannotCommit(GameTestHelper helper) {
        withSss(helper, fixture -> {
            var player = fixture.player;
            var hostile = fixture.mob(0, 0, 3);
            ServerRating.healthLost(player, player.damageSources().mobAttack(hostile), 4, player.getMaxHealth());
            var before = ServerRating.snapshot(player);
            helper.assertTrue(before.effectiveRank() == RatingRank.SSS && !before.canAfford(Ability.BODYSLAM.cost()),
                    "Fixture did not retain SSS below the required spendable balance");
            long pressedAt = System.nanoTime();
            edge(player, 1, MODIFIER, PRESS, pressedAt - 1);
            edge(player, 2, ULTIMATE_SNEAK, PRESS, pressedAt);
            after(helper, fixture, 5, () -> {
                edge(player, 2, ULTIMATE_SNEAK, COMPLETE, pressedAt + 250_000_000L);
                helper.assertTrue(!BodyslamManager.isActorActive(player) && !protectedNow(player)
                                && UltimateCooldown.remainingShared(player) == 0
                                && ServerRating.snapshot(player).availableUnits() == before.availableUnits(),
                        "An unaffordable ultimate started or changed the balance");
                succeed(helper, fixture);
            });
        });
    }

    @GameTest(template = ARENA, batch = "ticket_13_direct", timeoutTicks = 210)
    public static void directCutProtectsThroughTheShowAndStartsBothCooldownsAtEnd(GameTestHelper helper) {
        withSss(helper, fixture -> {
            var player = fixture.player;
            sword(player);
            var target = fixture.mob(0, 0, 3);
            var bystander = fixture.mob(0, 0, 8);
            confirm(helper, fixture, true, () -> {
                var cut = DimensionCutManager.snapshot(player);
                helper.assertTrue(cut != null && cut.timeStopSource() == null && TimeStopManager.snapshot(player) == null,
                        "Direct cut triggered a world stop or failed to launch");
                helper.assertTrue(!EntityFreezeManager.isFrozen(bystander), "Direct cut froze a bystander");
                assertProtectedAndNoCooldown(helper, player);
                after(helper, fixture, 10, () -> assertProtectedAndNoCooldown(helper, player));
                int length = (int) (cut.performanceEnds() - cut.performanceStarted());
                after(helper, fixture, length - 1, () -> {
                    assertProtectedAndNoCooldown(helper, player);
                    near(helper, target.getHealth(), 100, "Cut damage before the ending cue");
                });
                after(helper, fixture, length + 1, () -> {
                    helper.assertTrue(!DimensionCutManager.isActorActive(player) && !protectedNow(player), "Cut retained actor protection");
                    helper.assertTrue(target.getHealth() < 100, "Direct cut never resolved its legal target");
                    near(helper, bystander.getHealth(), 100, "Direct cut reached a target outside its volume");
                    near(helper, ServerRating.score(player), 0, "Direct cut settlement");
                    var cutDeadline = UltimateCooldown.deadline(player, UltimateCooldown.Kind.DIMENSION_CUT);
                    near(helper, cutDeadline, cut.performanceEnds() + 1800, "Cooldown start clock");
                    near(helper, UltimateCooldown.deadline(player, UltimateCooldown.Kind.BODYSLAM), cutDeadline, "Shared cooldown");
                    succeed(helper, fixture);
                });
            });
        });
    }

    @GameTest(template = ARENA, batch = "ticket_13_range", timeoutTicks = 370)
    public static void cutCrossesNormalDeadlineThenLeavesRangeAndResolvesOnce(GameTestHelper helper) {
        withSss(helper, fixture -> {
            var player = fixture.player;
            sword(player);
            var target = fixture.mob(0, 0, 3);
            var locked = fixture.mob(0, 0, 4);
            locked.setInvulnerable(true);
            var stop = startStop(helper, player);
            var transaction = TimeStopManager.execution(player, stop.source()).transaction();
            after(helper, fixture, 170, () -> confirm(helper, fixture, false, () -> {
                var cut = DimensionCutManager.snapshot(player);
                helper.assertTrue(cut != null && stop.source().equals(cut.timeStopSource()) && transaction.derived() != null
                        && transaction.derived().ability() == Ability.DIMENSION_CUT, "Cut did not consume the original stop's slot");
                after(helper, fixture, 10, () -> {
                    helper.assertTrue(EntityFreezeManager.hasSource(target, stop.source()), "The normal deadline cut the committed lease short");
                    var destination = stop.center().add(stop.radius() + 2, 0, 0);
                    EntityFreezeManager.withMovementAllowed(player, () -> player.setPos(destination));
                    TimeStopManager.observe(player);
                    helper.assertTrue(TimeStopManager.snapshot(player) == null && !EntityFreezeManager.hasSource(target, stop.source()),
                            "Range exit did not release world freeze immediately");
                    helper.assertTrue(transaction.phase() == AbilityTransaction.Phase.WAITING_FOR_DERIVED
                                    && DimensionCutManager.isActorActive(player), "World thaw also closed the committed cut");
                    assertProtectedAndNoCooldown(helper, player);
                    long inputAt = System.nanoTime();
                    edge(player, 3, MODIFIER, PRESS, inputAt);
                    edge(player, 4, ULTIMATE_SNEAK, PRESS, inputAt + 1);
                    edge(player, 4, ULTIMATE_SNEAK, COMPLETE, inputAt + 250_000_001L);
                    helper.assertTrue(DimensionCutManager.snapshot(player).instanceId().equals(cut.instanceId()),
                            "A second request replaced the committed cut after world thaw");
                });
                int length = (int) (cut.performanceEnds() - cut.performanceStarted());
                after(helper, fixture, length + 1, () -> {
                    float health = target.getHealth();
                    helper.assertTrue(health < 100 && !DimensionCutManager.isActorActive(player), "Detached cut failed to resolve");
                    near(helper, locked.getHealth(), 100, "Invulnerable target after the final cut");
                    near(helper, ServerRating.score(player), 0, "Time stop and cut single highest-fee settlement");
                    after(helper, fixture, 5, () -> {
                        near(helper, target.getHealth(), health, "Detached cut repeated its final damage");
                        succeed(helper, fixture);
                    });
                });
            }));
        });
    }

    @GameTest(template = ARENA, batch = "ticket_13_overlap", timeoutTicks = 230)
    public static void cutLeavesItsStopButResolvesOnceInsideAnother(GameTestHelper helper) {
        withSss(helper, fixture -> {
            var caster = fixture.player;
            var otherCaster = StageFiveEvasionGameTests.player(helper);
            Runnable cleanupOther = () -> StageFiveEvasionGameTests.cleanup(otherCaster);
            afterWithCleanup(helper, fixture, cleanupOther, 1,
                    () -> ServerRating.basicParry(otherCaster, PerfectCounterattack.nextActionId()));
            afterWithCleanup(helper, fixture, cleanupOther, 12,
                    () -> ServerRating.redeemDodge(otherCaster, PerfectCounterattack.nextActionId(), 200, true));
            afterWithCleanup(helper, fixture, cleanupOther, 23,
                    () -> ServerRating.redeemDodge(otherCaster, PerfectCounterattack.nextActionId(), 100, true));
            afterWithCleanup(helper, fixture, cleanupOther, 34, () -> {
                sword(caster);
                var firstStop = startStop(helper, caster);
                var transaction = TimeStopManager.execution(caster, firstStop.source()).transaction();
                double radius = firstStop.radius();
                otherCaster.setPos(firstStop.center().add(0, radius + 2, 0));
                otherCaster.setOnGround(true);
                caster.setPos(firstStop.center().add(0, 3, 0));
                var foreignHeldTarget = fixture.mob(0, 3, 3);
                var legalTarget = fixture.mob(0, 0, 3);
                var bystander = fixture.mob(0, radius + 4, 0);
                for (var target : List.of(foreignHeldTarget, legalTarget)) {
                    target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(500);
                    target.setHealth(500);
                    TimeStopManager.observe(target);
                }
                confirm(helper, fixture, false, cleanupOther, () -> {
                    var cut = DimensionCutManager.snapshot(caster);
                    helper.assertTrue(cut != null && firstStop.source().equals(cut.timeStopSource()),
                            "The cut did not commit under the first stop");
                    var firstStopHolds = Set.of(firstStop.source(), cut.instanceId());
                    helper.assertTrue(EntityFreezeManager.sources(foreignHeldTarget).equals(firstStopHolds)
                                    && EntityFreezeManager.sources(legalTarget).equals(firstStopHolds),
                            "The cut did not snapshot and hold both targets before the second stop");
                    int length = (int) (cut.performanceEnds() - cut.performanceStarted());
                    double damage = PveDamage.against(PveDamage.Move.PERFECT_DIMENSION_CUT, PveDamage.snapshot(caster), 0, 0);
                    var secondStop = startStop(helper, otherCaster);
                    helper.assertTrue(secondStop.remainingTicks() > length + 6
                                    && !secondStop.source().equals(firstStop.source())
                                    && EntityFreezeManager.sources(foreignHeldTarget).equals(Set.of(firstStop.source(), secondStop.source(), cut.instanceId()))
                                    && EntityFreezeManager.sources(legalTarget).equals(firstStopHolds)
                                    && EntityFreezeManager.sources(bystander).equals(Set.of(secondStop.source())),
                            "The second stop did not acquire just the overlapping target and its bystander through resolution");

                    var destination = firstStop.center().add(0, radius + 1, 0);
                    EntityFreezeManager.withMovementAllowed(caster, () -> caster.setPos(destination));
                    helper.assertTrue(caster.position().distanceTo(firstStop.center()) > radius
                                    && caster.position().distanceTo(secondStop.center()) < secondStop.radius(),
                            "The caster did not cross into the second stop only");
                    TimeStopManager.observe(caster);
                    helper.assertTrue(TimeStopManager.snapshot(caster) == null
                                    && transaction.phase() == AbilityTransaction.Phase.WAITING_FOR_DERIVED
                                    && DimensionCutManager.isActorActive(caster),
                            "Range exit ended the committed cut or kept the first world stop active");
                    helper.assertTrue(secondStop.source().equals(TimeStopManager.sourceId(otherCaster))
                                    && EntityFreezeManager.sources(foreignHeldTarget).equals(Set.of(secondStop.source(), cut.instanceId()))
                                    && EntityFreezeManager.sources(legalTarget).equals(Set.of(cut.instanceId()))
                                    && EntityFreezeManager.sources(bystander).equals(Set.of(secondStop.source())),
                            "Range exit removed a required cut hold or disturbed the surviving world leases");
                    helper.assertTrue(!CommonHooks.onPlayerAttackTarget(caster, legalTarget),
                            "The detached caster could make an ordinary attack");
                    assertProtectedAndNoCooldown(helper, caster);

                    afterWithCleanup(helper, fixture, cleanupOther, length - 1, () -> {
                        helper.assertTrue(DimensionCutManager.isActorActive(caster) && !CommonHooks.onPlayerAttackTarget(caster, legalTarget),
                                "The cut did not survive until its final cue with ordinary attacks still blocked");
                        var bounds = legalTarget.getBoundingBox();
                        var cutBounds = new SlashVolume.Bounds(bounds.minX, bounds.minY, bounds.minZ, bounds.maxX, bounds.maxY, bounds.maxZ);
                        var origin = cut.origin();
                        helper.assertTrue(legalTarget.position().distanceTo(firstStop.center()) <= radius
                                        && legalTarget.position().distanceTo(secondStop.center()) > secondStop.radius()
                                        && DimensionCutTargets.intersects(origin.x, origin.y, origin.z, cutBounds)
                                        && EntityFreezeManager.sources(legalTarget).equals(Set.of(cut.instanceId())),
                                "The legal target did not remain in the original cut volume with only the cut hold");
                        near(helper, legalTarget.getHealth(), 500, "Legal target health before the final cue");
                    });
                    afterWithCleanup(helper, fixture, cleanupOther, length + 1, () -> {
                        TimeStopManager.observe(caster);
                        helper.assertTrue(!DimensionCutManager.isActorActive(caster)
                                        && EntityFreezeManager.sources(caster).equals(Set.of(secondStop.source()))
                                        && !CommonHooks.onPlayerAttackTarget(caster, legalTarget),
                                "The finished cut left its actor hold behind or let the caster act inside the surviving stop");
                        near(helper, legalTarget.getHealth(), 500 - damage, "Exactly one perfect cut on the legal target");
                        near(helper, foreignHeldTarget.getHealth(), 500, "Damage to the overlapping target held by the second stop");
                        helper.assertTrue(secondStop.source().equals(TimeStopManager.sourceId(otherCaster))
                                        && EntityFreezeManager.sources(foreignHeldTarget).equals(Set.of(secondStop.source()))
                                        && EntityFreezeManager.sources(legalTarget).isEmpty()
                                        && EntityFreezeManager.sources(bystander).equals(Set.of(secondStop.source())),
                                "Cut settlement removed or retained the wrong world leases");
                        afterWithCleanup(helper, fixture, cleanupOther, 5, () -> {
                            near(helper, legalTarget.getHealth(), 500 - damage, "Repeated detached cut damage");
                            near(helper, bystander.getHealth(), 100, "Damage to the second stop's bystander");
                            cleanupOther.run();
                            succeed(helper, fixture);
                        });
                    });
                });
            });
        });
    }

    @GameTest(template = ARENA, batch = "ticket_13_garden_cooldown", timeoutTicks = 75)
    public static void gardenStartsIts1500TickCooldownWhenEffectsEnd(GameTestHelper helper) {
        withS(helper, fixture -> {
            var caster = fixture.player;
            var target = fixture.mob(0, 0, 3);
            var chunk = caster.chunkPosition();
            for (int offsetX = -1; offsetX <= 1; offsetX++) {
                for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
                    helper.getLevel().getChunk(chunk.x + offsetX, chunk.z + offsetZ);
                }
            }
            helper.assertTrue(DomainSkills.beginGardenDirect(caster) && DomainSkills.isCasting(caster),
                    "The direct Garden did not begin casting");
            near(helper, DomainSkills.gardenCooldown(caster), 0, "Garden cooldown while casting");
            after(helper, fixture, 14, () -> {
                var wardens = helper.getLevel().getEntitiesOfClass(Warden.class,
                        target.getBoundingBox().inflate(DomainSkills.RADIUS), DomainSkills::isGardenWarden);
                helper.assertTrue(DomainSkills.hidden(caster) && wardens.size() == 1, "Garden did not become active");
                near(helper, DomainSkills.gardenCooldown(caster), 0, "Garden cooldown while active");
                target.invulnerableTime = 0;
                target.hurt(caster.damageSources().genericKill(), 1000);
                helper.assertTrue(!target.isAlive() && wardens.getFirst().isRemoved() && !DomainSkills.hidden(caster),
                        "Garden effects did not end on the contestant's death");
                near(helper, DomainSkills.gardenCooldown(caster), 1500, "Garden cooldown at effects-end");
                near(helper, DomainSkills.voidCooldown(caster), 0, "Void cooldown after Garden");
                near(helper, UltimateCooldown.remainingShared(caster), 0, "Shared ultimate cooldown after Garden");
                succeed(helper, fixture);
            });
        });
    }

    @GameTest(template = ARENA, batch = "ticket_13_slam", timeoutTicks = 830)
    public static void superSlamCommitsBeforeOrdinarySssExpires(GameTestHelper helper) {
        withSss(helper, fixture -> {
            var player = fixture.player;
            int until = (int) (ServerRating.snapshot(player).sssDeadline() - ParryManager.clock(player));
            after(helper, fixture, until - 17, () -> {
                var target = fixture.mob(0, 0, 3);
                var stop = startStop(helper, player);
                var transaction = TimeStopManager.execution(player, stop.source()).transaction();
                confirm(helper, fixture, false, () -> {
                    helper.assertTrue(BodyslamManager.isActorActive(player) && transaction.derived() != null
                            && transaction.derived().ability() == Ability.BODYSLAM, "Slam did not commit as the only stop derivation");
                    after(helper, fixture, 18, () -> {
                        helper.assertTrue(ServerRating.snapshot(player).expiryPending() && BodyslamManager.isActorActive(player),
                                "Ordinary SSS expiry interrupted the committed slam");
                        assertProtectedAndNoCooldown(helper, player);
                    });
                    int maxShow = BodyslamTimeline.A.end(BodyslamTimeline.Branch.SUPER) + 1;
                    after(helper, fixture, maxShow, () -> {
                        helper.assertTrue(!BodyslamManager.isActorActive(player) && !protectedNow(player), "Slam left a protected actor behind");
                        helper.assertTrue(target.getHealth() < 100 && UltimateCooldown.remainingShared(player) > 0,
                                "Committed slam did not resolve a valid target or start its cooldown");
                        near(helper, ServerRating.score(player), 0, "Time stop and slam single highest-fee settlement");
                        succeed(helper, fixture);
                    });
                });
            });
        });
    }

    private static void confirm(GameTestHelper helper, StageEightPunchGameTests.Fixture fixture, boolean direct, Runnable afterCommit) {
        confirm(helper, fixture, direct, () -> {}, afterCommit);
    }

    private static void confirm(GameTestHelper helper, StageEightPunchGameTests.Fixture fixture, boolean direct,
                                Runnable cleanup, Runnable afterCommit) {
        var player = fixture.player;
        long pressedAt = System.nanoTime();
        if (direct) edge(player, 1, MODIFIER, PRESS, pressedAt - 1);
        edge(player, 2, ULTIMATE_SNEAK, PRESS, pressedAt);
        afterWithCleanup(helper, fixture, cleanup, 5, () -> {
            edge(player, 2, ULTIMATE_SNEAK, COMPLETE, pressedAt + 250_000_000L);
            edge(player, 2, ULTIMATE_SNEAK, RELEASE, pressedAt + 250_000_001L);
            if (direct) edge(player, 1, MODIFIER, RELEASE, pressedAt + 250_000_002L);
            afterCommit.run();
        });
    }

    private static void afterWithCleanup(GameTestHelper helper, StageEightPunchGameTests.Fixture fixture,
                                         Runnable cleanup, int ticks, Runnable test) {
        after(helper, fixture, ticks, () -> {
            try {
                test.run();
            } catch (RuntimeException | Error failure) {
                try { cleanup.run(); } catch (RuntimeException | Error cleanupFailure) { failure.addSuppressed(cleanupFailure); }
                throw failure;
            }
        });
    }

    private static TimeStopManager.Snapshot startStop(GameTestHelper helper, ServerPlayer player) {
        var input = new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(player));
        helper.assertTrue(ServerInputArbiter.parry(player, input), "Right-click rejected by the server arbiter");
        ParryManager.handle(player, input);
        var stop = TimeStopManager.snapshot(player);
        helper.assertTrue(stop != null, "SSS fixture did not start rated time stop");
        return stop;
    }

    private static void sword(ServerPlayer player) {
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
    }

    private static boolean protectedNow(ServerPlayer player) {
        return DefenseProtection.immuneTo(player, player.damageSources().magic());
    }

    private static void assertProtectedAndNoCooldown(GameTestHelper helper, ServerPlayer player) {
        helper.assertTrue(protectedNow(player) && !player.hurt(player.damageSources().magic(), 5), "Ultimate show allowed damage");
        near(helper, UltimateCooldown.remainingShared(player), 0, "Cooldown during the ultimate show");
    }

    private Ticket13UltimateGameTests() {}
}
