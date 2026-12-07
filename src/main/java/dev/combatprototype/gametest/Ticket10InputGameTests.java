package dev.combatprototype.gametest;

import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.DomainSkills;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.input.ServerInputArbiter;
import dev.combatprototype.network.CombatNetworking;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.network.PhaseDashInputPayload;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static dev.combatprototype.input.DerivedGesture.TICK_NANOS;
import static dev.combatprototype.network.DerivedSkillInputPayload.*;

@GameTestHolder("combatprototype_23a")
@PrefixGameTestTemplate(false)
public final class Ticket10InputGameTests {
    @GameTest(template = "stage_two_arena", batch = "ticket_10_input", timeoutTicks = 55)
    public static void directVoidRequiresAReleaseAndSecondPressWithinSixTicks(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        seedA(helper, player);
        helper.runAfterDelay(22, () -> {
            helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.A, "Expected A rank");
            long receipt = System.nanoTime();
            edge(player, 1, MODIFIER, PRESS, receipt);
            edge(player, 2, DIRECT_BACK, PRESS, receipt + 1);
            edge(player, 3, DIRECT_BACK, PRESS, receipt + 2);
            helper.assertTrue(!DomainSkills.isCasting(player), "Repeated back press committed while the first edge was still held");
            edge(player, 2, DIRECT_BACK, RELEASE, receipt + 3);
            edge(player, 2, DIRECT_BACK, CANCEL, receipt + 4);
            click(player, 3, DIRECT_BACK, receipt + 5);
            long firstBack = receipt + 10;
            click(player, 4, DIRECT_BACK, firstBack);
            helper.assertTrue(!DomainSkills.isCasting(player), "A cancelled or replayed back press paired with a fresh tap");
            helper.runAfterDelay(7, () -> {
                long nextBack = firstBack + 7 * TICK_NANOS;
                click(player, 5, DIRECT_BACK, nextBack);
                helper.assertTrue(!DomainSkills.isCasting(player), "Seven ticks incorrectly confirmed the old tap");
                helper.runAfterDelay(6, () -> {
                    try (fixture) {
                        long finalBack = nextBack + 6 * TICK_NANOS;
                        edge(player, 6, DIRECT_BACK, PRESS, finalBack);
                        helper.assertTrue(DomainSkills.isCasting(player), "The second back press at the six-tick boundary did not begin Void");
                        edge(player, 6, DIRECT_BACK, RELEASE, finalBack + 1);
                        edge(player, 1, MODIFIER, RELEASE, finalBack + 2);
                        helper.assertTrue(DomainSkills.voidCooldown(player) == 0, "Void cooldown started before expansion");
                    }
                    helper.succeed();
                });
            });
        });
    }

    @GameTest(template = "stage_two_arena", batch = "ticket_10_input", timeoutTicks = 75)
    public static void higherRanksRejectSmallRequestsAndSssStillDerivesGarden(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        seedA(helper, player);
        helper.runAfterDelay(22, () -> redeem(player, 100));
        helper.runAfterDelay(33, () -> {
            rejectSmallRequests(helper, player, RatingRank.S, 1);
            redeem(player, 100);
        });
        helper.runAfterDelay(44, () -> {
            rejectSmallRequests(helper, player, RatingRank.SS, 9);
            redeem(player, 200);
        });
        helper.runAfterDelay(55, () -> {
            try (fixture) {
                rejectSmallRequests(helper, player, RatingRank.SSS, 17);
                fixture.mob(0, 0, 3);
                var stop = BuiltinDefenseEffects.activateRated(player, ParryOutcome.TIME_STOP);
                helper.assertTrue(stop != null, "SSS time stop did not commit");
                try {
                    click(player, 25, BACK);
                    click(player, 26, BACK);
                    helper.assertTrue(DomainSkills.isCasting(player), "SSS lost the existing S-family Garden route");
                } finally {
                    stop.stop();
                }
            }
            helper.succeed();
        });
    }

    @GameTest(template = "stage_two_arena", batch = "ticket_10_input", timeoutTicks = 45)
    public static void ordinaryPhaseCannotDeriveAfterRankingUpToA(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        var enemy = fixture.mob(0, 0, 1.5);
        var parry = new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(player));
        helper.assertTrue(ServerInputArbiter.parry(player, parry), "Basic parry input was not accepted");
        ParryManager.handle(player, parry);
        player.invulnerableTime = 0;
        helper.assertTrue(!player.hurt(player.damageSources().mobAttack(enemy), 5) && ParryManager.isOrdinaryPhased(player),
                "Hostile contact did not start ordinary phase");
        helper.runAfterDelay(11, () -> redeem(player, 200));
        helper.runAfterDelay(22, () -> {
            try (fixture) {
                helper.assertTrue(ParryManager.isOrdinaryPhased(player), "Ordinary phase ended before the rank transition");
                rejectSmallRequests(helper, player, RatingRank.A, 2);
                var position = player.position();
                jabEdge(player, 10, PhaseDashInputPayload.PRESS);
                jabEdge(player, 10, PhaseDashInputPayload.RELEASE);
                jabEdge(player, 11, PhaseDashInputPayload.PRESS);
                click(player, 12, ATTACK);
                click(player, 13, ATTACK);
                click(player, 14, BACK);
                click(player, 15, BACK);
                helper.assertTrue(!PhaseDashManager.isActorActive(player) && !DomainSkills.isCasting(player)
                        && player.position().equals(position), "An empty-hand state gesture derived from ordinary phase");
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                click(player, 16, ATTACK);
                click(player, 17, ATTACK);
                click(player, 18, BACK);
                click(player, 19, BACK);
                helper.assertTrue(!SusanooManager.isActorActive(player) && !FinisherManager.isActorActive(player)
                        && ParryManager.isOrdinaryPhased(player), "A sword state gesture claimed or ended ordinary phase");
                StageEightPunchGameTests.near(helper, ServerRating.score(player), 875, "Rejected ordinary-phase input score");
            }
            helper.succeed();
        });
    }

    private static void rejectSmallRequests(GameTestHelper helper, ServerPlayer player, RatingRank rank, long first) {
        helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == rank, "Expected " + rank + " rank");
        double score = ServerRating.score(player);
        var position = player.position();
        edge(player, first, MODIFIER, PRESS, System.nanoTime());
        click(player, first + 1, DIRECT_ATTACK);
        click(player, first + 2, DIRECT_BACK);
        click(player, first + 3, DIRECT_BACK);
        edge(player, first, MODIFIER, RELEASE, System.nanoTime());
        helper.assertTrue(!PhaseDashManager.isActorActive(player) && !DomainSkills.isCasting(player)
                && player.position().equals(position), rank + " ran an empty-hand small ability");

        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        edge(player, first + 4, MODIFIER, PRESS, System.nanoTime());
        click(player, first + 5, DIRECT_ATTACK);
        click(player, first + 6, DIRECT_BACK);
        click(player, first + 7, DIRECT_BACK);
        edge(player, first + 4, MODIFIER, RELEASE, System.nanoTime());
        helper.assertTrue(!SusanooManager.isActorActive(player) && !FinisherManager.isActorActive(player),
                rank + " ran a sword small ability");
        StageEightPunchGameTests.near(helper, ServerRating.score(player), score, rank + " rejection score");
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
    }

    private static void seedA(GameTestHelper helper, ServerPlayer player) {
        ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
        helper.runAfterDelay(11, () -> redeem(player, 200));
    }

    private static void redeem(ServerPlayer player, int ticks) {
        ServerRating.redeemDodge(player, PerfectCounterattack.nextActionId(), ticks, true);
    }

    private static void click(ServerPlayer player, long sequence, byte binding) {
        click(player, sequence, binding, System.nanoTime());
    }

    private static void click(ServerPlayer player, long sequence, byte binding, long receipt) {
        edge(player, sequence, binding, PRESS, receipt);
        edge(player, sequence, binding, RELEASE, receipt + 1);
    }

    private static void edge(ServerPlayer player, long sequence, byte binding, byte action, long receipt) {
        CombatNetworking.receiveDerived(player, new DerivedSkillInputPayload(sequence, binding, action), receipt);
    }

    private static void jabEdge(ServerPlayer player, long sequence, byte action) {
        var input = new PhaseDashInputPayload(sequence, action, 0, ParryManager.clock(player));
        CombatNetworking.receivePhaseDash(player, input, System.nanoTime());
    }

    private Ticket10InputGameTests() {}
}
